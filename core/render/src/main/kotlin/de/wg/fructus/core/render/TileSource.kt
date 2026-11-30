// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pixels of the source, read one region at a time so that a 50 MP export never needs the whole
 * image in one texture. core/codec will add a source backed by BitmapRegionDecoder.
 */
interface TileSource {
    val size: PixelSize

    /** Unpremultiplied RGBA, 8 bits per channel, rows top to bottom, tightly packed. */
    fun readRgba8(region: PixelRect): ByteBuffer
}

/** A source held in memory as a [Bitmap]; any config that [Bitmap.getPixels] can read. */
class BitmapTileSource(private val bitmap: Bitmap) : TileSource {
    override val size: PixelSize = PixelSize(bitmap.width, bitmap.height)

    override fun readRgba8(region: PixelRect): ByteBuffer {
        val argb = IntArray(region.width * region.height)
        bitmap.getPixels(argb, 0, region.width, region.left, region.top, region.width, region.height)
        return argbToRgba(argb)
    }
}

/**
 * Packs unpremultiplied ARGB colour ints into RGBA bytes. Swaps red and blue in an int array and
 * copies it in one bulk put: byte by byte, a 12 MP preview took seconds.
 */
internal fun argbToRgba(argb: IntArray): ByteBuffer {
    val buffer = ByteBuffer.allocateDirect(argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    buffer.asIntBuffer().put(IntArray(argb.size) { swapRedBlue(argb[it]) })
    return buffer
}

/** Turns RGBA bytes back into unpremultiplied ARGB colour ints. */
internal fun rgbaToArgb(rgba: ByteBuffer, count: Int): IntArray {
    val out = IntArray(count)
    rgba.rewind()
    rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(out)
    for (i in out.indices) out[i] = swapRedBlue(out[i])
    return out
}

/** ARGB as an int and RGBA bytes read as a little-endian int (ABGR) differ only in red and blue. */
private fun swapRedBlue(c: Int): Int = (c and 0xff00ff00.toInt()) or (c ushr 16 and 0xff) or (c and 0xff shl 16)
