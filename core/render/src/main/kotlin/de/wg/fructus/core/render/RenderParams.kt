// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/** Transfer function of the pixel values handed to the pipeline. */
enum class Transfer(val uniform: Int) {
    /** The sRGB curve, used by sRGB and Display P3. */
    SRGB(0),

    /** Values are already linear light. */
    LINEAR(1),
}

/**
 * Parameters of the render chain (PLAN 6.2 steps 1, 4, 8, 12, 15). How slider values map to
 * these numbers is fixed in M3; here they are the numbers the shaders take.
 */
data class RenderParams(
    /** Step 4: exposure in stops; the linear value is multiplied by 2^exposureEv. */
    val exposureEv: Float = 0f,
    /** Step 8: slope in log space around 18.45 % grey; 1 changes nothing. */
    val contrast: Float = 1f,
    /** Step 12: quarter turns, mirror and crop. */
    val geometry: Geometry = Geometry(),
    /** Step 1 and 15: transfer function of source and output. */
    val transfer: Transfer = Transfer.SRGB,
    /** Step 15: dither amplitude in 8-bit steps peak to peak; 0 switches it off. */
    val dither: Float = 1f,
)

/** Luminance weights of the sRGB and Rec. 709 primaries. */
internal val LUMA_SRGB = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
