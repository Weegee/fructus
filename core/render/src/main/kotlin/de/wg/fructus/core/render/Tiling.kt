// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.max
import kotlin.math.roundToInt

/** Edge of an export tile in pixels (PLAN 6.8). */
const val EXPORT_TILE: Int = 2048

/** Long edge of the preview texture in pixels (PLAN 6.8). */
const val PREVIEW_LONG_EDGE: Int = 2048

/** Splits an output of [size] into tiles of at most [tile] x [tile], row by row, each pixel once. */
fun tiles(size: PixelSize, tile: Int = EXPORT_TILE): List<PixelRect> {
    require(tile > 0) { "tile must be positive: $tile" }
    val result = ArrayList<PixelRect>()
    for (y in 0 until size.height step tile) {
        for (x in 0 until size.width step tile) {
            result += PixelRect(x, y, minOf(tile, size.width - x), minOf(tile, size.height - y))
        }
    }
    return result
}

/**
 * The area a tile is drawn on when the sharpness passes need [margin] texels around it: the tile grown by
 * the margin on every side and cut at the edge of the image of [full] size. Where it is cut, the blur
 * repeats the edge texel, which is what it does at the edge of the whole image.
 */
fun withMargin(tile: PixelRect, full: PixelSize, margin: Int): PixelRect {
    val left = max(0, tile.left - margin)
    val top = max(0, tile.top - margin)
    return PixelRect(left, top, minOf(full.width, tile.right + margin) - left, minOf(full.height, tile.bottom + margin) - top)
}

/** Size of the preview: the source scaled down to [longEdge] on its long side, never up. */
fun previewSize(source: PixelSize, longEdge: Int = PREVIEW_LONG_EDGE): PixelSize {
    val long = max(source.width, source.height)
    if (long <= longEdge) return source
    val scale = longEdge.toDouble() / long
    return PixelSize(
        max(1, (source.width * scale).roundToInt()),
        max(1, (source.height * scale).roundToInt()),
    )
}
