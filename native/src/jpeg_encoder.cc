// SPDX-License-Identifier: GPL-3.0-or-later
// JPEG export with jpegli: YCbCr, 4:4:4 or 4:2:0, optional progressive, ICC (APP2) and XMP
// (APP1) embedded. Transparent pixels are composited over white. Rows are read from the bitmap's own
// pixels, so no full-size copy is made next to jpegli's coefficient arrays.
#include "bitmap_pixels.h"

#include <csetjmp>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>

#include "lib/jpegli/encode.h"

namespace {

struct ErrorManager {
    jpeg_error_mgr pub;
    jmp_buf jump;
    char message[JMSG_LENGTH_MAX];
};

void on_error(j_common_ptr cinfo) {
    auto *err = reinterpret_cast<ErrorManager *>(cinfo->err);
    (*cinfo->err->format_message)(cinfo, err->message);
    longjmp(err->jump, 1);
}

void on_message(j_common_ptr, int) {}

const char kXmpSignature[] = "http://ns.adobe.com/xap/1.0/";  // followed by a NUL byte

}  // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_de_wg_fructus_core_codec_NativeCodec_encodeJpeg(
        JNIEnv *env, jclass, jobject bitmap, jint quality, jboolean chroma444,
        jboolean progressive, jbyteArray icc_array, jbyteArray xmp_array) {
    if (quality < 1 || quality > 100) {
        fr_throw(env, "java/lang/IllegalArgumentException", "JPEG quality must be 1..100");
        return nullptr;
    }
    size_t icc_size = 0, xmp_size = 0;
    uint8_t *icc = fr_bytes(env, icc_array, &icc_size);
    uint8_t *xmp = fr_bytes(env, xmp_array, &xmp_size);
    fr_bitmap_view px;
    if (!fr_bitmap_lock(env, bitmap, &px)) {
        free(icc);
        free(xmp);
        return nullptr;
    }

    // Everything the longjmp path touches lives outside the setjmp scope.
    jpeg_compress_struct cinfo;
    ErrorManager err;
    unsigned char *out = nullptr;
    unsigned long out_size = 0;
    std::vector<uint8_t> row(static_cast<size_t>(px.width) * 3);
    std::vector<uint8_t> app1;
    jbyteArray result = nullptr;

    cinfo.err = jpegli_std_error(&err.pub);
    err.pub.error_exit = on_error;
    err.pub.emit_message = on_message;
    if (setjmp(err.jump)) {
        jpegli_destroy_compress(&cinfo);
        fr_bitmap_unlock(env, bitmap);
        free(out);
        char msg[JMSG_LENGTH_MAX + 32];
        snprintf(msg, sizeof msg, "JPEG encoding failed: %s", err.message);
        fr_throw(env, "java/lang/IllegalStateException", msg);
        goto cleanup;
    }
    jpegli_create_compress(&cinfo);
    jpegli_mem_dest(&cinfo, &out, &out_size);
    cinfo.image_width = px.width;
    cinfo.image_height = px.height;
    cinfo.input_components = 3;
    cinfo.in_color_space = JCS_RGB;
    jpegli_set_defaults(&cinfo);
    jpegli_set_quality(&cinfo, quality, TRUE);
    {
        int h = chroma444 ? 1 : 2;
        cinfo.comp_info[0].h_samp_factor = h;
        cinfo.comp_info[0].v_samp_factor = h;
        for (int c = 1; c < 3; c++) {
            cinfo.comp_info[c].h_samp_factor = 1;
            cinfo.comp_info[c].v_samp_factor = 1;
        }
    }
    jpegli_set_progressive_level(&cinfo, progressive ? 2 : 0);
    cinfo.optimize_coding = TRUE;
    jpegli_start_compress(&cinfo, TRUE);
    if (xmp != nullptr) {
        size_t sig = sizeof kXmpSignature;  // includes the NUL byte
        if (xmp_size + sig <= 65533) {
            app1.resize(sig + xmp_size);
            memcpy(app1.data(), kXmpSignature, sig);
            memcpy(app1.data() + sig, xmp, xmp_size);
            jpegli_write_marker(&cinfo, JPEG_APP0 + 1, app1.data(),
                                static_cast<unsigned int>(app1.size()));
        }
    }
    if (icc != nullptr) {
        jpegli_write_icc_profile(&cinfo, icc, static_cast<unsigned int>(icc_size));
    }
    while (cinfo.next_scanline < cinfo.image_height) {
        const uint8_t *s = px.rgba + static_cast<size_t>(cinfo.next_scanline) * px.stride;
        uint8_t *d = row.data();
        for (uint32_t x = 0; x < px.width; x++, s += 4, d += 3) {
            unsigned a = s[3];
            for (int c = 0; c < 3; c++) {
                if (a == 255) {
                    d[c] = s[c];
                } else if (px.premultiplied) {
                    // Premultiplied colour over white is the colour plus the white let through.
                    unsigned v = s[c] + (255u - a);
                    d[c] = static_cast<uint8_t>(v > 255 ? 255 : v);
                } else {
                    d[c] = static_cast<uint8_t>((s[c] * a + 255u * (255u - a) + 127u) / 255u);
                }
            }
        }
        JSAMPROW rows[1] = {row.data()};
        jpegli_write_scanlines(&cinfo, rows, 1);
    }
    jpegli_finish_compress(&cinfo);
    jpegli_destroy_compress(&cinfo);
    fr_bitmap_unlock(env, bitmap);
    result = fr_new_byte_array(env, out, out_size);
    free(out);
cleanup:
    free(icc);
    free(xmp);
    return result;
}
