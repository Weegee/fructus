// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.Geometry
import de.wg.fructus.core.render.PixelRect
import de.wg.fructus.core.render.RenderParams

/**
 * Slider values to shader numbers. Provisional until M3 fixes the scales from the measurements:
 * exposure ±100 is ±2 stops, contrast ±100 is a slope of 0.5 to 1.5. The other tools have no
 * shader yet and change nothing in the image.
 *
 * [source] is the decoded source before the turns. The geometry is the edit's turns, mirror,
 * angle and crop in whole pixels of that source ([de.wg.fructus.core.edit.Crop.pixels], T-RES-1).
 * With [angleAndCrop] false only turns and mirror are mapped: the crop view draws the angle and
 * the frame itself, over the whole turned image.
 */
fun EditState.toRenderParams(source: ImageSize, angleAndCrop: Boolean = true): RenderParams = RenderParams(
    exposureEv = this[Adjustment.EXPOSURE] / 50f,
    contrast = 1f + this[Adjustment.CONTRAST] / 200f,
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
