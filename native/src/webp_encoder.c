// SPDX-License-Identifier: GPL-3.0-or-later
// WebP export with libwebp: lossy or lossless, ICC and XMP as RIFF chunks via libwebpmux.
#include "bitmap_pixels.h"

#include <stdio.h>
#include <stdlib.h>
#include <webp/encode.h>
#include <webp/mux.h>

static jbyteArray wrap_with_chunks(JNIEnv *env, const WebPMemoryWriter *writer,
                                   const uint8_t *icc, size_t icc_size,
                                   const uint8_t *xmp, size_t xmp_size) {
    if (icc == NULL && xmp == NULL) {
        return fr_new_byte_array(env, writer->mem, writer->size);
    }
    WebPData image = {writer->mem, writer->size};
    WebPMux *mux = WebPMuxNew();
    if (mux == NULL || WebPMuxSetImage(mux, &image, 0) != WEBP_MUX_OK) {
        WebPMuxDelete(mux);
        fr_throw(env, "java/lang/IllegalStateException", "WebP mux could not take the image");
        return NULL;
    }
    WebPData icc_data = {icc, icc_size};
    WebPData xmp_data = {xmp, xmp_size};
    if ((icc != NULL && WebPMuxSetChunk(mux, "ICCP", &icc_data, 0) != WEBP_MUX_OK) ||
        (xmp != NULL && WebPMuxSetChunk(mux, "XMP ", &xmp_data, 0) != WEBP_MUX_OK)) {
        WebPMuxDelete(mux);
        fr_throw(env, "java/lang/IllegalStateException", "WebP mux could not add metadata");
        return NULL;
    }
    WebPData out = {NULL, 0};
    jbyteArray result = NULL;
    if (WebPMuxAssemble(mux, &out) == WEBP_MUX_OK) {
        result = fr_new_byte_array(env, out.bytes, out.size);
    } else {
        fr_throw(env, "java/lang/IllegalStateException", "WebP mux could not assemble the file");
    }
    WebPDataClear(&out);
    WebPMuxDelete(mux);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_de_wg_fructus_core_codec_NativeCodec_encodeWebp(
        JNIEnv *env, jclass clazz, jobject bitmap, jboolean lossless, jint quality,
        jint method, jboolean exact, jbyteArray icc_array, jbyteArray xmp_array) {
    (void) clazz;
    if (quality < 0 || quality > 100 || method < 0 || method > 6) {
        fr_throw(env, "java/lang/IllegalArgumentException",
                 "WebP quality must be 0..100 and method 0..6");
        return NULL;
    }
    fr_pixels px;
    if (!fr_pixels_from_bitmap(env, bitmap, &px)) return NULL;

    WebPConfig config;
    WebPPicture picture;
    WebPMemoryWriter writer;
    WebPMemoryWriterInit(&writer);
    jbyteArray result = NULL;
    if (!WebPConfigInit(&config) || !WebPPictureInit(&picture)) {
        fr_throw(env, "java/lang/IllegalStateException", "libwebp version mismatch");
        goto done;
    }
    if (lossless) {
        WebPConfigLosslessPreset(&config, method);
        config.quality = (float) quality;  // effort for lossless
    } else {
        config.quality = (float) quality;
        config.method = method;
        config.use_sharp_yuv = 1;
    }
    config.exact = exact ? 1 : 0;
    // Sharp YUV is applied by WebPEncode when it converts an ARGB picture. A picture imported as YUV (use_argb 0) is
    // converted at import with the plain method, and config.use_sharp_yuv would have no effect.
    picture.use_argb = 1;
    picture.width = (int) px.width;
    picture.height = (int) px.height;
    int imported = px.has_alpha
            ? WebPPictureImportRGBA(&picture, px.rgba, (int) px.width * 4)
            : WebPPictureImportRGBX(&picture, px.rgba, (int) px.width * 4);
    // The picture holds its own copy now: free ours before the encoder allocates its working memory.
    fr_pixels_free(&px);
    if (!imported) {
        fr_throw(env, "java/lang/OutOfMemoryError", "no memory for WebP picture");
        goto done;
    }
    picture.writer = WebPMemoryWrite;
    picture.custom_ptr = &writer;
    if (!WebPEncode(&config, &picture)) {
        char msg[64];
        snprintf(msg, sizeof msg, "WebP encoding failed (error %d)", picture.error_code);
        fr_throw(env, "java/lang/IllegalStateException", msg);
        goto done;
    }
    size_t icc_size = 0, xmp_size = 0;
    uint8_t *icc = fr_bytes(env, icc_array, &icc_size);
    uint8_t *xmp = fr_bytes(env, xmp_array, &xmp_size);
    result = wrap_with_chunks(env, &writer, icc, icc_size, xmp, xmp_size);
    free(icc);
    free(xmp);
done:
    WebPPictureFree(&picture);
    WebPMemoryWriterClear(&writer);
    fr_pixels_free(&px);
    return result;
}
