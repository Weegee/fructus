// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/**
 * The measure image Auto computes its slider values from ([GlesRenderer.measure]): the analysis image after the
 * local and tone passes. [rgba] holds four floats per pixel, linear light in the primaries of the source, row 0 at
 * the top; alpha is as the passes deliver it.
 */
class MeasureImage(val width: Int, val height: Int, val rgba: FloatArray) {
    init {
        require(rgba.size == width * height * 4) { "rgba holds ${rgba.size} floats, not 4 x $width x $height" }
    }
}
