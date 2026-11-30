// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.graphics.Gainmap
import android.graphics.Matrix
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor

/**
 * The same geometry at the resolution of a gainmap of [gainmap] size that belongs to an image of
 * [image] size (PLAN 6.10, "Edit Ultra HDR images"). Turns, mirror and angle stay (the angle
 * turns about the image centre, which scales with the picture); the crop is scaled and widened to
 * whole gainmap pixels so that the gainmap still covers the cropped image.
 */
fun Geometry.forGainmap(image: PixelSize, gainmap: PixelSize): Geometry {
    val c = crop ?: return this
    val uprightImage = uprightSize(image)
    val uprightGainmap = uprightSize(gainmap)
    val fx = uprightGainmap.width.toDouble() / uprightImage.width
    val fy = uprightGainmap.height.toDouble() / uprightImage.height
    if (isStraight) {
        // The crop may poke out of the image; the edge is clamped there, as for the image.
        val left = floor(c.left * fx).toInt()
        val top = floor(c.top * fy).toInt()
        val right = maxOf(left + 1, ceil(c.right * fx - EPSILON).toInt())
        val bottom = maxOf(top + 1, ceil(c.bottom * fy - EPSILON).toInt())
        return copy(crop = PixelRect(left, top, right - left, bottom - top))
    }
    val left = floor(c.left * fx).toInt().coerceIn(0, uprightGainmap.width - 1)
    val top = floor(c.top * fy).toInt().coerceIn(0, uprightGainmap.height - 1)
    val right = ceil(c.right * fx - EPSILON).toInt().coerceIn(left + 1, uprightGainmap.width)
    val bottom = ceil(c.bottom * fy - EPSILON).toInt().coerceIn(top + 1, uprightGainmap.height)
    return copy(crop = PixelRect(left, top, right - left, bottom - top))
}

/** Guards [ceil] against rounding noise when the crop edge falls exactly on a gainmap pixel. */
private const val EPSILON = 1e-9

/**
 * Carries a gainmap through an edit. Geometry (step 12) is applied at gainmap resolution; the
 * per-pixel steps (1, 4, 8, 15) leave it as it is, so the HDR rendition is the edited SDR image
 * times the gainmap (PLAN 6.10, INFERRED until the visual check T-HDR-2).
 */
object GainmapCarry {
    /**
     * A new gainmap with the metadata of [gainmap] and contents edited like an image of [image]
     * size rendered with [params]. Exact without an angle: 90° turns, mirror and crop move whole
     * pixels; with an angle the gainmap is resampled bilinearly.
     */
    fun carry(gainmap: Gainmap, image: PixelSize, params: RenderParams): Gainmap {
        val contents = gainmap.gainmapContents
        val geometry = params.geometry.forGainmap(image, PixelSize(contents.width, contents.height))
        return Gainmap(gainmap, transform(contents, geometry))
    }

    /** [contents] moved by [geometry]; keeps the bitmap config (ALPHA_8 or ARGB_8888). */
    fun transform(contents: Bitmap, geometry: Geometry): Bitmap {
        val size = PixelSize(contents.width, contents.height)
        if (geometry.isStraight) return straighten(contents, geometry)
        val out = geometry.outputSize(size)
        val region = geometry.sourceRegion(size, PixelRect(0, 0, out.width, out.height))
        val turns = Math.floorMod(geometry.quarterTurns, 4)
        if (turns == 0 && !geometry.mirror) {
            if (region.width == size.width && region.height == size.height) return contents
            return Bitmap.createBitmap(contents, region.left, region.top, region.width, region.height)
        }
        val matrix = Matrix().apply {
            postRotate(90f * turns)
            if (geometry.mirror) postScale(-1f, 1f)
        }
        return Bitmap.createBitmap(contents, region.left, region.top, region.width, region.height, matrix, false)
    }
}

/** Resamples [contents] with an angle: bytes in, bytes out, so that the maths is plain Kotlin. */
private fun straighten(contents: Bitmap, geometry: Geometry): Bitmap {
    val config = if (contents.config == Bitmap.Config.ALPHA_8) Bitmap.Config.ALPHA_8 else Bitmap.Config.ARGB_8888
    val plain = if (contents.config == config) contents else contents.copy(config, false)
    val size = PixelSize(plain.width, plain.height)
    val bytesPerPixel = if (config == Bitmap.Config.ALPHA_8) 1 else 4
    val input = ByteArray(size.width * size.height * bytesPerPixel)
    plain.copyPixelsToBuffer(ByteBuffer.wrap(input))
    val out = geometry.outputSize(size)
    val space = contents.colorSpace
    val bitmap = if (config == Bitmap.Config.ALPHA_8 || space == null) Bitmap.createBitmap(out.width, out.height, config)
    else Bitmap.createBitmap(out.width, out.height, config, true, space)
    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(resampleBilinear(input, size, bytesPerPixel, geometry)))
    return bitmap
}

/**
 * The output of [geometry] for [input], rows of [size] with [bytesPerPixel] channels of 8 bits:
 * every output texel takes the bilinear mean of the four texels around its source position, with
 * the edge clamped.
 */
internal fun resampleBilinear(input: ByteArray, size: PixelSize, bytesPerPixel: Int, geometry: Geometry): ByteArray {
    val out = geometry.outputSize(size)
    val result = ByteArray(out.width * out.height * bytesPerPixel)
    for (y in 0 until out.height) for (x in 0 until out.width) {
        val p = geometry.sourcePosition(size, x, y)
        val x0 = floor(p.x).toInt()
        val y0 = floor(p.y).toInt()
        val fx = p.x - x0
        val fy = p.y - y0
        val xa = x0.coerceIn(0, size.width - 1)
        val xb = (x0 + 1).coerceIn(0, size.width - 1)
        val ya = y0.coerceIn(0, size.height - 1)
        val yb = (y0 + 1).coerceIn(0, size.height - 1)
        for (c in 0 until bytesPerPixel) {
            fun at(tx: Int, ty: Int) = (input[(ty * size.width + tx) * bytesPerPixel + c].toInt() and 0xff).toDouble()
            val top = at(xa, ya) * (1 - fx) + at(xb, ya) * fx
            val bottom = at(xa, yb) * (1 - fx) + at(xb, yb) * fx
            result[(y * out.width + x) * bytesPerPixel + c] = (top * (1 - fy) + bottom * fy + 0.5).toInt().coerceIn(0, 255).toByte()
        }
    }
    return result
}
