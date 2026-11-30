// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

/** Maps EXIF orientations to the size and pixel positions of the upright image. */
object Orientation {
    /** Size of the upright image for a stored image of [w] x [h]. */
    fun uprightSize(orientation: Int, w: Int, h: Int): Pair<Int, Int> =
        if (orientation in 5..8) h to w else w to h

    /** Position in the stored image that appears at ([x], [y]) of the upright image. */
    fun storedPoint(orientation: Int, w: Int, h: Int, x: Int, y: Int): Pair<Int, Int> = when (orientation) {
        1 -> x to y
        2 -> (w - 1 - x) to y
        3 -> (w - 1 - x) to (h - 1 - y)
        4 -> x to (h - 1 - y)
        5 -> y to x
        6 -> y to (h - 1 - x)
        7 -> (w - 1 - y) to (h - 1 - x)
        8 -> (w - 1 - y) to x
        else -> throw IllegalArgumentException("EXIF orientation $orientation")
    }
}
