// SPDX-License-Identifier: GPL-3.0-or-later
#ifndef FRUCTUS_BITMAP_PIXELS_H
#define FRUCTUS_BITMAP_PIXELS_H

#include <jni.h>
#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/** Straight (not premultiplied) RGBA copy of an ARGB_8888 bitmap, rows packed tightly. */
typedef struct {
    uint32_t width;
    uint32_t height;
    int has_alpha;  /* 1 if any pixel has alpha below 255 */
    uint8_t *rgba;  /* width * height * 4 bytes, owned, free with fr_pixels_free */
} fr_pixels;

/** Copies the bitmap; on failure throws a Java exception and returns 0. */
int fr_pixels_from_bitmap(JNIEnv *env, jobject bitmap, fr_pixels *out);
void fr_pixels_free(fr_pixels *pixels);

/** Throws exception class `cls` with `message`. */
void fr_throw(JNIEnv *env, const char *cls, const char *message);

/** Copies a Java byte array or returns NULL with *size 0 for null. */
uint8_t *fr_bytes(JNIEnv *env, jbyteArray array, size_t *size);

/** New Java byte array with the given bytes, or NULL after throwing OutOfMemoryError. */
jbyteArray fr_new_byte_array(JNIEnv *env, const uint8_t *data, size_t size);

#ifdef __cplusplus
}
#endif

#endif
