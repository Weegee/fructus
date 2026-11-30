// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/** Width and height in pixels. */
data class PixelSize(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "size must be positive: ${width}x$height" }
    }
}

/** A rectangle of whole pixels; [left] and [top] are inclusive. */
data class PixelRect(val left: Int, val top: Int, val width: Int, val height: Int) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height
}

/** An integer point. */
data class Texel(val x: Int, val y: Int)

/**
 * Step 12 without an angle: [quarterTurns] clockwise, then a horizontal mirror, then [crop] in
 * the upright frame. All three are exact; no pixel is resampled.
 */
data class Geometry(
    val quarterTurns: Int = 0,
    val mirror: Boolean = false,
    val crop: PixelRect? = null,
) {
    private val turns: Int get() = Math.floorMod(quarterTurns, 4)

    fun uprightSize(source: PixelSize): PixelSize =
        if (turns % 2 == 1) PixelSize(source.height, source.width) else source

    /** Size of the export: the upright source, or the crop when there is one (T-RES-1). */
    fun outputSize(source: PixelSize): PixelSize {
        val upright = uprightSize(source)
        val c = crop ?: return upright
        require(c.left >= 0 && c.top >= 0 && c.right <= upright.width && c.bottom <= upright.height) {
            "crop $c lies outside ${upright.width}x${upright.height}"
        }
        return PixelSize(c.width, c.height)
    }

    /** The source texel that the output texel ([x], [y]) shows. */
    fun sourceTexel(source: PixelSize, x: Int, y: Int): Texel {
        val upright = uprightSize(source)
        var ux = x + (crop?.left ?: 0)
        val uy = y + (crop?.top ?: 0)
        if (mirror) ux = upright.width - 1 - ux
        return when (turns) {
            1 -> Texel(uy, source.height - 1 - ux)
            2 -> Texel(source.width - 1 - ux, source.height - 1 - uy)
            3 -> Texel(source.width - 1 - uy, ux)
            else -> Texel(ux, uy)
        }
    }

    /** Offset, x axis and y axis of the integer map from output texels to source texels. */
    fun affine(source: PixelSize): Triple<Texel, Texel, Texel> {
        val o = sourceTexel(source, 0, 0)
        val px = sourceTexel(source, 1, 0)
        val py = sourceTexel(source, 0, 1)
        return Triple(o, Texel(px.x - o.x, px.y - o.y), Texel(py.x - o.x, py.y - o.y))
    }

    /** The smallest source rectangle that an output [tile] reads. */
    fun sourceRegion(source: PixelSize, tile: PixelRect): PixelRect {
        val corners = listOf(
            sourceTexel(source, tile.left, tile.top),
            sourceTexel(source, tile.right - 1, tile.top),
            sourceTexel(source, tile.left, tile.bottom - 1),
            sourceTexel(source, tile.right - 1, tile.bottom - 1),
        )
        val x0 = corners.minOf { it.x }
        val y0 = corners.minOf { it.y }
        return PixelRect(x0, y0, corners.maxOf { it.x } - x0 + 1, corners.maxOf { it.y } - y0 + 1)
    }
}
