// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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

/** A point in continuous coordinates. */
data class Point(val x: Double, val y: Double)

/** Taps of the resampling kernel before and after the sample position: Lanczos-3 reads 6 per axis. */
const val KERNEL_BEFORE: Int = 2
const val KERNEL_AFTER: Int = 3

/**
 * Step 12: [quarterTurns] clockwise, then a horizontal mirror, then straightening by [angle], then
 * [crop] in the upright frame.
 *
 * Without an angle all of it is exact: no pixel is resampled. With an angle, the upright image
 * is turned [angle] degrees clockwise (y down) about its centre and each output pixel is one
 * resample of the source with a Lanczos-3 kernel (`geometry.frag`). The crop is whole pixels of
 * the upright pixel grid; with an angle it may poke out of the image by less than a pixel, and
 * samples are then clamped to the edge. Output pixel (i, j) has its centre at the upright point
 * R(-angle) * (left + i + 0.5 - W/2, top + j + 0.5 - H/2) + (W/2, H/2), W x H being the upright size.
 */
data class Geometry(
    val quarterTurns: Int = 0,
    val mirror: Boolean = false,
    val crop: PixelRect? = null,
    /** Straightening angle in degrees, clockwise with y down, about the centre of the upright image. */
    val angle: Double = 0.0,
) {
    init {
        require(angle.isFinite()) { "angle must be finite: $angle" }
    }

    private val turns: Int get() = Math.floorMod(quarterTurns, 4)

    /** True when the image is resampled; false when every output pixel is one source pixel. */
    val isStraight: Boolean get() = angle != 0.0

    /** Cosine of [angle]. */
    val angleCos: Double get() = cos(angle * PI / 180)

    /** Sine of [angle]. */
    val angleSin: Double get() = sin(angle * PI / 180)

    fun uprightSize(source: PixelSize): PixelSize =
        if (turns % 2 == 1) PixelSize(source.height, source.width) else source

    /** Size of the export: the upright source, or the crop when there is one (T-RES-1). */
    fun outputSize(source: PixelSize): PixelSize {
        val upright = uprightSize(source)
        val c = crop ?: return upright
        require(c.width > 0 && c.height > 0) { "crop $c is empty" }
        // With an angle the crop may poke out by under a pixel; the rest is clamped to the edge.
        require(isStraight || (c.left >= 0 && c.top >= 0 && c.right <= upright.width && c.bottom <= upright.height)) {
            "crop $c lies outside ${upright.width}x${upright.height}"
        }
        return PixelSize(c.width, c.height)
    }

    /** The source texel that the output texel ([x], [y]) shows; exact, so only without an angle. */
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

    /** Offset and axes of the integer map from texels of the upright image to source texels: no crop, no angle. */
    fun uprightAffine(source: PixelSize): Triple<Texel, Texel, Texel> = copy(crop = null, angle = 0.0).affine(source)

    /**
     * The upright point, in texel coordinates (the centre of texel i is i), whose colour the
     * output texel ([x], [y]) takes; it is clamped to the image. At angle 0 this is the texel itself.
     */
    fun uprightSample(source: PixelSize, x: Int, y: Int): Point {
        val u = uprightSize(source)
        val vx = (crop?.left ?: 0) + x + 0.5 - u.width / 2.0
        val vy = (crop?.top ?: 0) + y + 0.5 - u.height / 2.0
        val px = angleCos * vx + angleSin * vy + u.width / 2.0 - 0.5
        val py = -angleSin * vx + angleCos * vy + u.height / 2.0 - 0.5
        return Point(px.coerceIn(0.0, u.width - 1.0), py.coerceIn(0.0, u.height - 1.0))
    }

    /** The source position, in texel coordinates, that the output texel ([x], [y]) samples. */
    fun sourcePosition(source: PixelSize, x: Int, y: Int): Point = toSource(source, uprightSample(source, x, y))

    private fun toSource(source: PixelSize, p: Point): Point {
        val (o, ax, ay) = uprightAffine(source)
        return Point(o.x + p.x * ax.x + p.y * ay.x, o.y + p.x * ax.y + p.y * ay.y)
    }

    /**
     * The smallest source rectangle that an output [tile] reads. With an angle it also holds the
     * kernel taps around every sample, and one more texel against rounding on the GPU. [extra] adds that many
     * texels on every side for the passes before the geometry (noise reduction): they see the real edge of the
     * image, not the clamped position the geometry samples at, so their margin counts from there.
     */
    fun sourceRegion(source: PixelSize, tile: PixelRect, extra: Int = 0): PixelRect {
        if (isStraight) return straightRegion(source, tile, extra)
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

    private fun straightRegion(source: PixelSize, tile: PixelRect, extra: Int): PixelRect {
        // The sample position is linear in the output texel and then clamped, which keeps it
        // inside the box of the four corner samples; the source map is a turn, so the box maps to a box.
        val up = listOf(
            uprightSample(source, tile.left, tile.top),
            uprightSample(source, tile.right - 1, tile.top),
            uprightSample(source, tile.left, tile.bottom - 1),
            uprightSample(source, tile.right - 1, tile.bottom - 1),
        )
        val box = listOf(
            Point(up.minOf { it.x }, up.minOf { it.y }), Point(up.maxOf { it.x }, up.minOf { it.y }),
            Point(up.minOf { it.x }, up.maxOf { it.y }), Point(up.maxOf { it.x }, up.maxOf { it.y }),
        ).map { toSource(source, it) }
        val x0 = max(0, floor(box.minOf { it.x }).toInt() - KERNEL_BEFORE - 1 - extra)
        val y0 = max(0, floor(box.minOf { it.y }).toInt() - KERNEL_BEFORE - 1 - extra)
        val x1 = min(source.width - 1, floor(box.maxOf { it.x }).toInt() + KERNEL_AFTER + 1 + extra)
        val y1 = min(source.height - 1, floor(box.maxOf { it.y }).toInt() + KERNEL_AFTER + 1 + extra)
        return PixelRect(x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    /**
     * This geometry for the same picture at another resolution, [from] being the source size
     * it is meant for and [to] the size of the scaled source (the preview, PLAN 6.8). The crop
     * keeps its centre and size in proportion; the angle is scale-free because it turns about
     * the image centre.
     */
    fun scaled(from: PixelSize, to: PixelSize): Geometry {
        val c = crop ?: return this
        val a = uprightSize(from)
        val b = uprightSize(to)
        val fx = b.width.toDouble() / a.width
        val fy = b.height.toDouble() / a.height
        val w = max(1, (c.width * fx).roundToInt())
        val h = max(1, (c.height * fy).roundToInt())
        val left = ((c.left + c.width / 2.0) * fx - w / 2.0).roundToInt()
        val top = ((c.top + c.height / 2.0) * fy - h / 2.0).roundToInt()
        if (isStraight) return copy(crop = PixelRect(left, top, w, h))
        val cw = min(w, b.width)
        val ch = min(h, b.height)
        return copy(crop = PixelRect(left.coerceIn(0, b.width - cw), top.coerceIn(0, b.height - ch), cw, ch))
    }
}

/** Largest edge of a square tile whose region of a source turned by [geometry] fits a texture of [limit]. */
fun tileLimit(geometry: Geometry, limit: Int): Int {
    if (!geometry.isStraight) return limit
    val spread = abs(geometry.angleCos) + abs(geometry.angleSin) // a tile turned by the angle needs this much box
    val margin = KERNEL_BEFORE + KERNEL_AFTER + 4
    return max(1, ((limit - margin) / spread).toInt())
}
