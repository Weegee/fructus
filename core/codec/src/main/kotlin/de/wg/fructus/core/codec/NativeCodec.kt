// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

/** Bridge to the native codecs in native/ (jpegli, libwebp, libultrahdr from M4 on). */
object NativeCodec {
    init {
        System.loadLibrary("fructus_native")
    }

    /** Version string of the native library, proves that the NDK build is packaged. */
    @JvmStatic
    external fun version(): String
}
