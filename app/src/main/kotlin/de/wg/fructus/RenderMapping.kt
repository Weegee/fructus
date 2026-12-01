// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.Geometry
import de.wg.fructus.core.render.PixelRect
import de.wg.fructus.core.render.PointSliders
import de.wg.fructus.core.render.RenderParams

/**
 * Slider values to render parameters. The point sliders (Black Point, Exposure, Brightness,
 * Contrast, Highlights, Shadows -, Saturation, Vibrance, Warmth, Tint) pass their values on; the
 * renderer turns them into shader numbers with the scales measured on the reference phone
 * (`core/render/.../shader/sliders.json`, `SliderMapping.kt`). Saturation +, Warmth and Tint are
 * provisional until M3b. The local sliders (Shadows +, Brilliance, Clarity, Sharpness, Noise,
 * Vignette) have no shader yet and change nothing in the image.
 *
 * [source] is the decoded source before the turns. The geometry is the edit's turns, mirror,
 * angle and crop in whole pixels of that source ([de.wg.fructus.core.edit.Crop.pixels], T-RES-1).
 * With [angleAndCrop] false only turns and mirror are mapped: the crop view draws the angle and
 * the frame itself, over the whole turned image.
 */
fun EditState.toRenderParams(source: ImageSize, angleAndCrop: Boolean = true): RenderParams = RenderParams(
    sliders = PointSliders(
        exposure = this[Adjustment.EXPOSURE],
        blackPoint = this[Adjustment.BLACK_POINT],
        brightness = this[Adjustment.BRIGHTNESS],
        contrast = this[Adjustment.CONTRAST],
        highlights = this[Adjustment.HIGHLIGHTS],
        shadows = this[Adjustment.SHADOWS],
        saturation = this[Adjustment.SATURATION],
        vibrance = this[Adjustment.VIBRANCE],
        warmth = this[Adjustment.WARMTH],
        tint = this[Adjustment.TINT],
    ),
    geometry = if (!angleAndCrop) Geometry(crop.quarterTurns, crop.mirror) else {
        val upright = crop.upright(source)
        val p = crop.pixels(upright)
        val whole = p.left == 0 && p.top == 0 && p.width == upright.width && p.height == upright.height
        Geometry(
            crop.quarterTurns, crop.mirror,
            if (whole && crop.angleTenths == 0) null else PixelRect(p.left, p.top, p.width, p.height),
            crop.angleDegrees,
        )
    },
)
