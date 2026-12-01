// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.ColorSpace

/** Transfer function of the pixel values handed to the pipeline. */
enum class Transfer(val uniform: Int) {
    /** The sRGB curve, used by sRGB and Display P3. */
    SRGB(0),

    /** Values are already linear light. */
    LINEAR(1),
}

/** Primaries the shaders work in: those of the source, whose encoding they keep. */
enum class Primaries(val lumaWeights: FloatArray) {
    SRGB(floatArrayOf(0.2126f, 0.7152f, 0.0722f)),
    DISPLAY_P3(floatArrayOf(0.2290f, 0.6917f, 0.0793f)),
    ;

    companion object {
        /** Display P3 for a source in Display P3, else sRGB (other wide spaces are treated as sRGB for now). */
        fun of(space: ColorSpace?): Primaries =
            if (space != null && space == ColorSpace.get(ColorSpace.Named.DISPLAY_P3)) DISPLAY_P3 else SRGB
    }
}

/**
 * Parameters of the render chain (PLAN 6.2 steps 1, 2, 4, 6, 8, 10, 11, 12, 13, 14, 15). The renderer turns the
 * slider values into the numbers of steps 2, 4, 6, 8, 11, 13 and 14 with [SliderTables] (`shader/sliders.json`).
 */
data class RenderParams(
    /** Steps 4 and 8: Black Point, Exposure, Highlights, Shadows -, Brightness, Contrast and the colour sliders. */
    val sliders: PointSliders = PointSliders(),
    /** Primaries of the source; the clip of steps 4 and 8 is the Display P3 container in either case. */
    val primaries: Primaries = Primaries.SRGB,
    /** Step 12: quarter turns, mirror and crop. */
    val geometry: Geometry = Geometry(),
    /** Step 13 Sharpness and step 14 Vignette; both read the size of the output. */
    val spatial: SpatialSliders = SpatialSliders(),
    /** Step 2 Noise Reduction, step 6 Brilliance (with Shadows above 0 from [sliders]) and step 11 Definition. */
    val local: LocalSliders = LocalSliders(),
    /** Step 10: the filter (a look or the body filter) with its strength; none by default. */
    val filter: FilterParams = FilterParams(),
    /** Step 1 and 15: transfer function of source and output. */
    val transfer: Transfer = Transfer.SRGB,
    /** Step 15: dither amplitude in 8-bit steps peak to peak; 0 switches it off. */
    val dither: Float = 1f,
)
