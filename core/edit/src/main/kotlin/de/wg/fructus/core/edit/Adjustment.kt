// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/**
 * The tools of the Adjust area in the order of the tool row (PLAN 4.3). [key] is stable: drafts
 * store it, so never rename a key.
 */
enum class Adjustment(val key: String, val min: Int, val max: Int = 100) {
    EXPOSURE("exposure", -100),
    BRILLIANCE("brilliance", -100),
    HIGHLIGHTS("highlights", -100),
    SHADOWS("shadows", -100),
    CONTRAST("contrast", -100),
    BRIGHTNESS("brightness", -100),
    BLACK_POINT("black_point", -100),
    SATURATION("saturation", -100),
    VIBRANCE("vibrance", -100),
    WARMTH("warmth", -100),
    TINT("tint", -100),
    SHARPNESS("sharpness", 0),
    CLARITY("clarity", 0),
    NOISE("noise", 0),
    VIGNETTE("vignette", -100),
    ;

    val range: IntRange get() = min..max

    companion object {
        fun ofKey(key: String): Adjustment? = entries.firstOrNull { it.key == key }
    }
}
