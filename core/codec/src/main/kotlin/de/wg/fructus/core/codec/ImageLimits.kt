// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

/** An image Fructus will not decode: too many pixels for any phone, or more than this one has memory for. */
class ImageTooLargeException(
    val width: Int,
    val height: Int,
    /** Bytes the export would need at its peak, or 0 when the pixel count alone ruled it out. */
    val neededBytes: Long = 0,
    /** Bytes the phone could give, or 0 when the pixel count alone ruled it out. */
    val availableBytes: Long = 0,
) : java.io.IOException("image of ${width}x$height pixels is too large") {
    val megapixels: Int get() = (width.toLong() * height / 1_000_000).toInt()
}

/**
 * What a full-size export of a photo costs and what the phone can give (PLAN 6.8, T-MEM-1). The export
 * decodes the session copy once at full size, renders into a second bitmap tile by tile and encodes from
 * that; the decoded source is freed before the encode. Pure arithmetic, so it runs as a JVM test.
 */
object ImageLimits {
    /** Largest accepted image in pixels; guards against decompression bombs (T-SEC-1). */
    const val MAX_PIXELS: Long = Codec.MAX_PIXELS

    /** Bytes of one ARGB_8888 pixel. */
    private const val PIXEL = 4L

    /** Fixed cost of the GL tile chain, the encoder state and the file bytes, in bytes. */
    private const val FIXED = 96L shl 20

    /** What the phone keeps for the rest of the system and the app, in bytes. */
    const val RESERVE: Long = 256L shl 20

    /** Peak native memory of an export at [width] x [height]: the decoded source plus the output bitmap, plus a tenth for the encoder. */
    fun exportPeakBytes(width: Int, height: Int): Long {
        val pixels = width.toLong() * height
        return pixels * PIXEL * 2 + pixels * PIXEL / 10 + FIXED
    }

    /** True when more pixels than [MAX_PIXELS] make the image unusable no matter how much memory is free. */
    fun tooManyPixels(width: Int, height: Int): Boolean = width.toLong() * height > MAX_PIXELS

    /**
     * Throws [ImageTooLargeException] when an export of [width] x [height] does not fit into [availableBytes] (minus [RESERVE]),
     * or when it has more than [MAX_PIXELS]. [availableBytes] null skips the memory part.
     */
    fun requireExportFits(width: Int, height: Int, availableBytes: Long?) {
        if (tooManyPixels(width, height)) throw ImageTooLargeException(width, height)
        if (availableBytes == null) return
        val needed = exportPeakBytes(width, height)
        if (needed > availableBytes - RESERVE) throw ImageTooLargeException(width, height, needed, availableBytes)
    }
}
