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
 * What a full-size export of a photo costs and what the phone can give (PLAN 6.8, T-MEM-1). The export decodes
 * the session copy once at full size, renders into a second bitmap tile by tile, frees the decoded source and
 * encodes from the output. The peak is the largest of three phases, each counted in bytes per pixel from reading
 * the code. `LargeImageDeviceTest` exported a 50 MP photo on a Pixel 8 Pro (2026-12-22), so that size fits; the
 * peak itself was not measured, and the Java heap limit, which a PNG repack can hit before the phone runs out of
 * memory, is not counted. Pure arithmetic, so it runs as a JVM test.
 */
object ImageLimits {
    /** Largest accepted image in pixels; guards against decompression bombs (T-SEC-1). */
    const val MAX_PIXELS: Long = Codec.MAX_PIXELS

    /** Fixed cost of the GL tile chain, the encoder state and the file bytes, in bytes. */
    private const val FIXED = 96L shl 20

    /** What the phone keeps for the rest of the system and the app, in bytes. */
    const val RESERVE: Long = 256L shl 20

    /**
     * Decoding a source that is not 8 bits (a wide-gamut or HDR file decodes to RGBA_F16): the decoded bitmap (8 bytes
     * a pixel) and its ARGB_8888 copy (4) exist together before the first is recycled.
     */
    const val DECODE_BYTES_PER_PIXEL: Long = 12

    /** Rendering: the decoded source (4) and the output bitmap (4). */
    const val RENDER_BYTES_PER_PIXEL: Long = 8

    /**
     * Encoding, by the format of the result. The output bitmap (4) is there in every case. JPEG adds jpegli's
     * coefficient arrays (6 for 4:4:4) and reads its rows straight from the bitmap, so decoding stays its worst
     * phase. WebP adds the encoder's picture (4) and its working
     * memory (lossless: transformed copy and hash chains, about 8; the native copy is freed after the import). PNG
     * adds the platform's file (up to 4), then the repack holds the joined image data, the inflated rows and the
     * packed and rebuilt file (together up to 12).
     */
    private fun encodeBytesPerPixel(format: ImageFormat): Long = when (format.exportFormat) {
        ImageFormat.JPEG, ImageFormat.HEIF -> 10
        ImageFormat.WEBP -> 16
        ImageFormat.PNG -> 20
    }

    /** The bytes per pixel of the worst phase for [format]; without a format, of the worst format. */
    fun peakBytesPerPixel(format: ImageFormat? = null): Long {
        val encode = if (format != null) encodeBytesPerPixel(format) else ImageFormat.entries.maxOf { encodeBytesPerPixel(it) }
        return maxOf(DECODE_BYTES_PER_PIXEL, RENDER_BYTES_PER_PIXEL, encode)
    }

    /** Peak memory of an export of a [format] file at [width] x [height]: its worst phase plus the fixed cost. */
    fun exportPeakBytes(width: Int, height: Int, format: ImageFormat? = null): Long =
        width.toLong() * height * peakBytesPerPixel(format) + FIXED

    /** True when more pixels than [MAX_PIXELS] make the image unusable no matter how much memory is free. */
    fun tooManyPixels(width: Int, height: Int): Boolean = width.toLong() * height > MAX_PIXELS

    /**
     * Throws [ImageTooLargeException] when an export of [width] x [height] does not fit into [availableBytes] (minus [RESERVE]),
     * or when it has more than [MAX_PIXELS]. [availableBytes] null skips the memory part. [format] is the format of the
     * source; null counts the worst format.
     */
    fun requireExportFits(width: Int, height: Int, availableBytes: Long?, format: ImageFormat? = null) {
        if (tooManyPixels(width, height)) throw ImageTooLargeException(width, height)
        if (availableBytes == null) return
        val needed = exportPeakBytes(width, height, format)
        if (needed > availableBytes - RESERVE) throw ImageTooLargeException(width, height, needed, availableBytes)
    }
}
