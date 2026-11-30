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

/** Packs unpremultiplied ARGB colour ints into RGBA bytes. */
internal fun argbToRgba(argb: IntArray): ByteBuffer {
    val buffer = ByteBuffer.allocateDirect(argb.size * 4).order(ByteOrder.nativeOrder())
    for (c in argb) {
        buffer.put((c ushr 16 and 0xff).toByte())
        buffer.put((c ushr 8 and 0xff).toByte())
        buffer.put((c and 0xff).toByte())
        buffer.put((c ushr 24 and 0xff).toByte())
    }
    buffer.flip()
    return buffer
}

/** Turns RGBA bytes back into unpremultiplied ARGB colour ints. */
internal fun rgbaToArgb(rgba: ByteBuffer, count: Int): IntArray {
    val out = IntArray(count)
    rgba.rewind()
    for (i in 0 until count) {
        val r = rgba.get().toInt() and 0xff
        val g = rgba.get().toInt() and 0xff
        val b = rgba.get().toInt() and 0xff
        val a = rgba.get().toInt() and 0xff
        out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
    }
    return out
}
