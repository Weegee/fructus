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

    /**
     * Names the pixels this source holds: the same number means the same pixels, so the preview may keep
     * what it computed from them. 0 means "not known"; nothing is kept then.
     */
    val identity: Long get() = 0L

    /**
     * Unpremultiplied RGBA, 8 bits per channel, rows top to bottom, tightly packed, as stored: in the
     * source's own colour space, which the shaders keep.
     */
    fun readRgba8(region: PixelRect): ByteBuffer
}

/**
 * A source held in memory as a [Bitmap]. It hands out the stored values, not colours converted to
 * sRGB ([Bitmap.getPixels] converts): a Display P3 bitmap stays P3, so whoever shows or saves the
 * result tags it with [Bitmap.getColorSpace] of the source. Any config works: HARDWARE and
 * RGBA_F16 are first copied to ARGB_8888 in the same colour space.
 */
class BitmapTileSource(internal val bitmap: Bitmap) : TileSource {
    override val size: PixelSize = PixelSize(bitmap.width, bitmap.height)

    /** [Bitmap.getGenerationId] is unique per content, also across bitmaps; a source bitmap is never written to. */
    override val identity: Long = bitmap.generationId.toLong() + 1L

    private val readable: Bitmap by lazy {
        if (bitmap.config == Bitmap.Config.HARDWARE) checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)) else bitmap
    }

    /**
     * The bitmap whose stored bytes are, row after row, what [readRgba8] hands out, so that a texture can take
     * them straight from it: ARGB_8888 without alpha (nothing to unpremultiply) and rows without padding. Null for
     * any other bitmap.
     */
    internal val whole: Bitmap?
        get() = readable.takeIf { it.config == Bitmap.Config.ARGB_8888 && !it.hasAlpha() && it.rowBytes == it.width * 4 }

    /**
     * Only for unpremultiplied bitmaps with alpha, which [Bitmap.createBitmap] cannot cut a region
     * from: all stored bytes at once, sliced per region.
     */
    private val storedBytes: ByteBuffer by lazy {
        ByteBuffer.allocateDirect(readable.byteCount).also { readable.copyPixelsToBuffer(it) }
    }

    override fun readRgba8(region: PixelRect): ByteBuffer {
        if (readable.config == Bitmap.Config.ARGB_8888 && readable.hasAlpha() && !readable.isPremultiplied) return slice(region)
        // A copy of just the region: copyPixelsToBuffer reads a whole bitmap.
        val piece = Bitmap.createBitmap(readable, region.left, region.top, region.width, region.height)
        val rgba8 = if (piece.config == Bitmap.Config.ARGB_8888) piece else checkNotNull(piece.copy(Bitmap.Config.ARGB_8888, false))
        try {
            check(rgba8.byteCount == region.width * region.height * 4) { "unexpected row padding" }
            // ARGB_8888 is stored as the bytes R, G, B, A: already what the texture wants.
            val buffer = ByteBuffer.allocateDirect(rgba8.byteCount).order(ByteOrder.LITTLE_ENDIAN)
            rgba8.copyPixelsToBuffer(buffer)
            buffer.rewind()
            if (rgba8.hasAlpha() && rgba8.isPremultiplied) unpremultiply(buffer)
            return buffer
        } finally {
            if (rgba8 !== bitmap && rgba8 !== readable) rgba8.recycle()
            if (piece !== rgba8 && piece !== bitmap && piece !== readable) piece.recycle()
        }
    }

    private fun slice(region: PixelRect): ByteBuffer {
        val stride = readable.rowBytes
        val out = ByteBuffer.allocateDirect(region.width * region.height * 4).order(ByteOrder.LITTLE_ENDIAN)
        val from = storedBytes.duplicate()
        for (row in 0 until region.height) {
            val start = (region.top + row) * stride + region.left * 4
            from.limit(start + region.width * 4).position(start)
            out.put(from)
        }
        out.rewind()
        return out
    }
}

/** Divides the colour channels of premultiplied RGBA bytes by alpha, in place; rounds like [Color.alpha] consumers expect. */
internal fun unpremultiply(rgba: ByteBuffer) {
    for (i in 0 until rgba.capacity() step 4) {
        val a = rgba.get(i + 3).toInt() and 0xff
        if (a == 0 || a == 255) continue
        for (c in 0..2) {
            val v = rgba.get(i + c).toInt() and 0xff
            rgba.put(i + c, minOf(255, (v * 255 + a / 2) / a).toByte())
        }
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

/**
 * Turns the first [count] pixels of RGBA bytes back into unpremultiplied ARGB colour ints, into [into] (its first
 * [count] entries; a larger array lets every tile of an export share one) or a new array.
 */
internal fun rgbaToArgb(rgba: ByteBuffer, count: Int, into: IntArray = IntArray(count)): IntArray {
    require(into.size >= count) { "$count colours do not fit into ${into.size}" }
    rgba.rewind()
    rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(into, 0, count)
    for (i in 0 until count) into[i] = swapRedBlue(into[i])
    return into
}

/** ARGB as an int and RGBA bytes read as a little-endian int (ABGR) differ only in red and blue. */
private fun swapRedBlue(c: Int): Int = (c and 0xff00ff00.toInt()) or (c ushr 16 and 0xff) or (c and 0xff shl 16)
