// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import android.graphics.Bitmap

/** Bridge to the bundled encoders in native/: jpegli for JPEG, libwebp for WebP. */
object NativeCodec {
    init {
        System.loadLibrary("fructus_native")
    }

    /** Version string of the native library with the bundled encoder versions. */
    @JvmStatic
    external fun version(): String

    /**
     * Encodes an ARGB_8888 [bitmap] as baseline or progressive YCbCr JPEG with jpegli.
     * Transparent pixels are composited over white. [icc] goes into APP2, [xmp] into APP1.
     */
    @JvmStatic
    external fun encodeJpeg(
        bitmap: Bitmap,
        quality: Int,
        chroma444: Boolean,
        progressive: Boolean,
        icc: ByteArray?,
        xmp: ByteArray?,
    ): ByteArray

    /**
     * Encodes an ARGB_8888 [bitmap] as WebP with libwebp. For [lossless] the [quality] is the
     * effort. [exact] keeps the colour under fully transparent pixels.
     */
    @JvmStatic
    external fun encodeWebp(
        bitmap: Bitmap,
        lossless: Boolean,
        quality: Int,
        method: Int,
        exact: Boolean,
        icc: ByteArray?,
        xmp: ByteArray?,
    ): ByteArray
}
