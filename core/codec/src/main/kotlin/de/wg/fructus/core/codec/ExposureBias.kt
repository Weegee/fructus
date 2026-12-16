// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException

/** Largest exposure compensation taken from a file, in EV either way; cameras offer at most a few stops. */
private const val MAX_BIAS_EV = 5.0

/**
 * The exposure compensation the camera recorded in [file] (EXIF ExposureBiasValue) in EV, which Auto takes as
 * intent. 0 when the file has none or cannot be read; limited to ±5 EV.
 */
fun exposureBiasEv(file: File): Double {
    val value = try {
        ExifInterface(file).getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
    } catch (e: IOException) {
        Double.NaN
    }
    return if (value.isFinite()) value.coerceIn(-MAX_BIAS_EV, MAX_BIAS_EV) else 0.0
}
