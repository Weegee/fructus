// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.Geometry
import de.wg.fructus.core.render.RenderParams

/**
 * Slider values to shader numbers. Provisional until M3 fixes the scales from the measurements:
 * exposure ±100 is ±2 stops, contrast ±100 is a slope of 0.5 to 1.5. The other tools have no
 * shader yet and change nothing in the image.
 *
 * [source] is the size of the image the render starts from. [angleAndCrop] is false while the
 * crop area shows the whole upright image: turns and mirror stay, angle and frame do not apply.
 * Temporary body: the render core's version replaces it and uses both.
 */
@Suppress("UNUSED_PARAMETER")
fun EditState.toRenderParams(source: ImageSize, angleAndCrop: Boolean = true): RenderParams = RenderParams(
    exposureEv = this[Adjustment.EXPOSURE] / 50f,
    contrast = 1f + this[Adjustment.CONTRAST] / 200f,
    geometry = Geometry(crop.quarterTurns, crop.mirror),
)
