// SPDX-License-Identifier: GPL-3.0-or-later
#include "bitmap_pixels.h"

#include <android/bitmap.h>
#include <stdlib.h>
#include <string.h>

void fr_throw(JNIEnv *env, const char *cls, const char *message) {
    jclass c = (*env)->FindClass(env, cls);
    if (c != NULL) {
        (*env)->ThrowNew(env, c, message);
    }
}

int fr_pixels_from_bitmap(JNIEnv *env, jobject bitmap, fr_pixels *out) {
    memset(out, 0, sizeof(*out));
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        fr_throw(env, "java/lang/IllegalArgumentException", "cannot read bitmap info");
        return 0;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        fr_throw(env, "java/lang/IllegalArgumentException", "bitmap must be ARGB_8888");
        return 0;
    }
    size_t row = (size_t) info.width * 4;
    uint8_t *rgba = malloc(row * info.height);
    if (rgba == NULL) {
        fr_throw(env, "java/lang/OutOfMemoryError", "no memory for bitmap copy");
        return 0;
    }
    void *src = NULL;
    if (AndroidBitmap_lockPixels(env, bitmap, &src) != ANDROID_BITMAP_RESULT_SUCCESS) {
        free(rgba);
        fr_throw(env, "java/lang/IllegalStateException", "cannot lock bitmap pixels");
        return 0;
    }
    int premultiplied = (info.flags & ANDROID_BITMAP_FLAGS_ALPHA_MASK) ==
                        ANDROID_BITMAP_FLAGS_ALPHA_PREMUL;
    int has_alpha = 0;
    for (uint32_t y = 0; y < info.height; y++) {
        const uint8_t *s = (const uint8_t *) src + (size_t) y * info.stride;
        uint8_t *d = rgba + y * row;
        memcpy(d, s, row);
        for (uint32_t x = 0; x < info.width; x++, d += 4) {
            uint8_t a = d[3];
            if (a == 255) continue;
            has_alpha = 1;
            if (!premultiplied) continue;
            if (a == 0) {
                d[0] = d[1] = d[2] = 0;
            } else {
                for (int c = 0; c < 3; c++) {
                    unsigned v = (d[c] * 255u + a / 2) / a;
                    d[c] = (uint8_t) (v > 255 ? 255 : v);
                }
            }
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    out->width = info.width;
    out->height = info.height;
    out->has_alpha = has_alpha;
    out->rgba = rgba;
    return 1;
}

int fr_bitmap_lock(JNIEnv *env, jobject bitmap, fr_bitmap_view *out) {
    memset(out, 0, sizeof(*out));
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        fr_throw(env, "java/lang/IllegalArgumentException", "cannot read bitmap info");
        return 0;
    }
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        fr_throw(env, "java/lang/IllegalArgumentException", "bitmap must be ARGB_8888");
        return 0;
    }
    void *src = NULL;
    if (AndroidBitmap_lockPixels(env, bitmap, &src) != ANDROID_BITMAP_RESULT_SUCCESS) {
        fr_throw(env, "java/lang/IllegalStateException", "cannot lock bitmap pixels");
        return 0;
    }
    out->width = info.width;
    out->height = info.height;
    out->stride = info.stride;
    out->premultiplied = (info.flags & ANDROID_BITMAP_FLAGS_ALPHA_MASK) ==
                         ANDROID_BITMAP_FLAGS_ALPHA_PREMUL;
    out->rgba = (const uint8_t *) src;
    return 1;
}

void fr_bitmap_unlock(JNIEnv *env, jobject bitmap) {
    AndroidBitmap_unlockPixels(env, bitmap);
}

void fr_pixels_free(fr_pixels *pixels) {
    free(pixels->rgba);
    pixels->rgba = NULL;
}

uint8_t *fr_bytes(JNIEnv *env, jbyteArray array, size_t *size) {
    *size = 0;
    if (array == NULL) return NULL;
    jsize n = (*env)->GetArrayLength(env, array);
    if (n == 0) return NULL;
    uint8_t *copy = malloc((size_t) n);
    if (copy == NULL) return NULL;
    (*env)->GetByteArrayRegion(env, array, 0, n, (jbyte *) copy);
    *size = (size_t) n;
    return copy;
}

jbyteArray fr_new_byte_array(JNIEnv *env, const uint8_t *data, size_t size) {
    jbyteArray array = (*env)->NewByteArray(env, (jsize) size);
    if (array != NULL) {
        (*env)->SetByteArrayRegion(env, array, 0, (jsize) size, (const jbyte *) data);
    }
    return array;
}
