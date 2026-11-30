// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import de.wg.fructus.R
import de.wg.fructus.core.edit.Adjustment

@StringRes
fun Adjustment?.label(): Int = when (this) {
    null -> R.string.tool_auto
    Adjustment.EXPOSURE -> R.string.tool_exposure
    Adjustment.BRILLIANCE -> R.string.tool_brilliance
    Adjustment.HIGHLIGHTS -> R.string.tool_highlights
    Adjustment.SHADOWS -> R.string.tool_shadows
    Adjustment.CONTRAST -> R.string.tool_contrast
    Adjustment.BRIGHTNESS -> R.string.tool_brightness
    Adjustment.BLACK_POINT -> R.string.tool_black_point
    Adjustment.SATURATION -> R.string.tool_saturation
    Adjustment.VIBRANCE -> R.string.tool_vibrance
    Adjustment.WARMTH -> R.string.tool_warmth
    Adjustment.TINT -> R.string.tool_tint
    Adjustment.SHARPNESS -> R.string.tool_sharpness
    Adjustment.CLARITY -> R.string.tool_clarity
    Adjustment.NOISE -> R.string.tool_noise
    Adjustment.VIGNETTE -> R.string.tool_vignette
}

@DrawableRes
fun Adjustment?.icon(): Int = when (this) {
    null -> R.drawable.ic_tool_auto
    Adjustment.EXPOSURE -> R.drawable.ic_tool_exposure
    Adjustment.BRILLIANCE -> R.drawable.ic_tool_brilliance
    Adjustment.HIGHLIGHTS -> R.drawable.ic_tool_highlights
    Adjustment.SHADOWS -> R.drawable.ic_tool_shadows
    Adjustment.CONTRAST -> R.drawable.ic_tool_contrast
    Adjustment.BRIGHTNESS -> R.drawable.ic_tool_brightness
    Adjustment.BLACK_POINT -> R.drawable.ic_tool_black_point
    Adjustment.SATURATION -> R.drawable.ic_tool_saturation
    Adjustment.VIBRANCE -> R.drawable.ic_tool_vibrance
    Adjustment.WARMTH -> R.drawable.ic_tool_warmth
    Adjustment.TINT -> R.drawable.ic_tool_tint
    Adjustment.SHARPNESS -> R.drawable.ic_tool_sharpness
    Adjustment.CLARITY -> R.drawable.ic_tool_clarity
    Adjustment.NOISE -> R.drawable.ic_tool_noise
    Adjustment.VIGNETTE -> R.drawable.ic_tool_vignette
}

/** A slider value as people read it: +26, −26 (with a real minus sign) or 0. */
fun formatValue(v: Int): String = when {
    v > 0 -> "+$v"
    v < 0 -> "−${-v}"
    else -> "0"
}

/**
 * A straighten angle as people read it: −3,5° in German, −3.5° in English, with a real minus
 * sign, a plus for the other direction and a plain 0°.
 */
fun formatAngle(tenths: Int, locale: java.util.Locale): String {
    if (tenths == 0) return "0°"
    val sep = java.text.DecimalFormatSymbols.getInstance(locale).decimalSeparator
    val a = kotlin.math.abs(tenths)
    return (if (tenths < 0) "−" else "+") + "${a / 10}$sep${a % 10}°"
}

/** A label of the straighten ruler: whole degrees with a real minus sign, no plus, locale digits. */
fun formatRulerLabel(degrees: Int, locale: java.util.Locale): String {
    val digits = java.text.NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = false }.format(kotlin.math.abs(degrees))
    return if (degrees < 0) "−$digits" else digits
}
