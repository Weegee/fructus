// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>

JNIEXPORT jstring JNICALL
Java_de_wg_fructus_core_codec_NativeCodec_version(JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, "fructus-native 2 (jpegli c7d342c, libwebp 1.6.0)");
}
