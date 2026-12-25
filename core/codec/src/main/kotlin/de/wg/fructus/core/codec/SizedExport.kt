// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import java.io.File

/** How [SizedExport.export] came to its file. */
enum class SizeNote {
    /** The plain export for the chosen quality. */
    NONE,

    /** Nothing was edited: the file is the original, byte for byte. */
    KEPT_ORIGINAL,

    /** "Optimal" would have been larger than the original; a lower quality fits and still looks the same. */
    LOWERED,

    /** The same, but the quality had to go under [SizeCap.VISIBLE_FLOOR]; the loss may show. */
    LOWERED_VISIBLY,

    /** The file is larger than the original and nothing short of losing detail would change that (PNG is lossless only). */
    STILL_LARGER,
}

/** What [SizedExport.export] wrote. */
class SizedResult(val bytes: Long, val note: SizeNote)

/**
 * [Codec.export] with the rule that "Optimal" is never larger than the original (entry pvt-dm6, PLAN 6.7).
 * For [ExportQuality.Optimal] in the format of the source, a result larger than the source is replaced by the
 * highest JPEG or lossy WebP quality that fits ([SizeCap]), by a PNG deflated at level 9, or, when nothing was
 * edited and nothing is to be removed, by the original bytes. HEIC sources become JPEG and are not compared: the
 * formats differ. A slider value ([ExportQuality.Level]) is the person's own choice and is not limited.
 */
object SizedExport {
    /** Most times the search is run again because the metadata took more bytes than it predicted. */
    private const val MAX_SEARCHES = 3

    /** Bytes at the start of a JPEG that hold its APP segments, where the gainmap's XMP lives. */
    private const val HEADER_SCAN = 512 * 1024

    /** Whether the XMP in the first bytes of [jpeg] names a gainmap (`hdrgm:`), so the file is an Ultra HDR JPEG. */
    fun hasGainmapMarker(jpeg: ByteArray): Boolean {
        val marker = "hdrgm:".toByteArray(Charsets.US_ASCII)
        val end = minOf(jpeg.size, HEADER_SCAN) - marker.size
        var i = 0
        while (i <= end) {
            if (jpeg[i] == marker[0] && marker.indices.all { jpeg[i + it] == marker[it] }) return true
            i++
        }
        return false
    }

    fun export(
        source: ByteArray,
        image: DecodedImage,
        quality: ExportQuality,
        target: File,
        software: String,
        removeLocation: Boolean = false,
        keepHdr: Boolean = true,
        /** Nothing was edited: the image equals the source. */
        unchanged: Boolean = false,
    ): SizedResult {
        val encoder = BitmapEncoder(source, image, software, removeLocation, keepHdr)
        // An unedited copy stays byte-identical to the source on purpose, even when Android handed the source over
        // with the location zeroed to 0° 0° (owner's decision, 2026-12-01). Re-encoding to drop that tag would cost
        // quality and size for no visible gain; "Remove location" re-encodes and drops it.
        val keepOriginal = unchanged && !(removeLocation && Codec.mentionsLocation(source)) && (keepHdr || image.gainmap == null)
        val losslessWebpSource = image.format == ImageFormat.WEBP && Repack.isLosslessWebp(source)
        return export(encoder, source, image.format, quality, target, keepOriginal, losslessWebpSource)
    }

    /** The two steps of an export, apart so that the search can be tested without a bitmap or a native encoder. */
    internal interface Encoder {
        /** The encoded pixels with ICC and XMP but without EXIF, in memory. */
        fun encode(spec: EncodeSpec): ByteArray

        /** Writes [bytes] to [file] and copies the EXIF into it; returns the size of the file. */
        fun commit(bytes: ByteArray, file: File): Long
    }

    /**
     * The export itself. The first encode is written with its metadata, since it is the file in the common case.
     * Only when it is too large does the search start: it encodes in memory, without EXIF, predicts the size of the
     * file as the encoded bytes plus what the metadata added to the first file, and writes the best candidate once,
     * checking the real size. Nothing but the final file touches the disk.
     */
    internal fun export(
        encoder: Encoder,
        source: ByteArray,
        format: ImageFormat,
        quality: ExportQuality,
        target: File,
        keepOriginal: Boolean,
        losslessWebpSource: Boolean,
    ): SizedResult {
        val spec = EncodeSpec.forExport(format, quality)
        if (quality != ExportQuality.Optimal || spec.format != format) {
            return SizedResult(encoder.commit(encoder.encode(spec), target), SizeNote.NONE)
        }
        val limit = source.size.toLong()
        if (keepOriginal) {
            target.writeBytes(source)
            return SizedResult(limit, SizeNote.KEPT_ORIGINAL)
        }
        return when (spec.format) {
            ImageFormat.JPEG -> lossyFrom(encoder, spec, target, limit, spec.quality)
            ImageFormat.PNG -> {
                val raw = encoder.encode(spec)
                val first = encoder.commit(raw, target)
                if (first <= limit) return SizedResult(first, SizeNote.NONE)
                // The same pixels deflated at level 9: no second encode, and no second write when it gains nothing.
                val packed = Repack.recompressPng(raw)
                val size = if (packed === raw) first else encoder.commit(packed, target)
                SizedResult(size, if (size <= limit) SizeNote.NONE else SizeNote.STILL_LARGER)
            }
            ImageFormat.WEBP -> {
                // A lossy original is not encoded losslessly first: that is the slowest and largest try, and it
                // almost never fits. The search starts at quality 100 instead.
                if (!losslessWebpSource) return lossyFrom(encoder, spec.copy(lossless = false), target, limit, 100)
                val raw = encoder.encode(spec)
                val first = encoder.commit(raw, target)
                if (first <= limit) return SizedResult(first, SizeNote.NONE)
                // A lossless original gets one more try at the slowest lossless effort before any loss.
                val slow = encoder.encode(spec.copy(quality = 100, webpMethod = 6))
                val size = encoder.commit(slow, target)
                if (size <= limit) return SizedResult(size, SizeNote.NONE)
                search(encoder, spec.copy(lossless = false), target, limit, 100, size, size - slow.size)
            }
            ImageFormat.HEIF -> SizedResult(encoder.commit(encoder.encode(spec), target), SizeNote.NONE)
        }
    }

    /** Encodes [spec] at [start] and writes it; when it is too large, lowers the quality from there. */
    private fun lossyFrom(encoder: Encoder, spec: EncodeSpec, target: File, limit: Long, start: Int): SizedResult {
        val raw = encoder.encode(spec.copy(quality = start))
        val first = encoder.commit(raw, target)
        if (first <= limit) return SizedResult(first, SizeNote.NONE)
        return search(encoder, spec, target, limit, start, first, first - raw.size)
    }

    /**
     * Lowers the quality of [spec] from [start] until the file is at most [limit] bytes. [startBytes] is the size of
     * the file that was too large and [overhead] the bytes its metadata took. The best candidate ends up in [target].
     */
    private fun search(encoder: Encoder, spec: EncodeSpec, target: File, limit: Long, start: Int, startBytes: Long, overhead: Long): SizedResult {
        var extra = overhead
        var last = SizedResult(0, SizeNote.STILL_LARGER)
        repeat(MAX_SEARCHES) {
            val fit = SizeCap.fit(
                limit, start, startBytes,
                encode = { q -> encoder.encode(spec.copy(quality = q, chroma444 = q >= EncodeSpec.CHROMA_444_MIN_QUALITY)) },
                sizeOf = { it.size + extra },
            )
            val size = encoder.commit(fit.best.result, target)
            val note = when {
                !fit.withinLimit -> SizeNote.STILL_LARGER
                fit.belowFloor -> SizeNote.LOWERED_VISIBLY
                else -> SizeNote.LOWERED
            }
            last = SizedResult(size, note)
            // The metadata of a smaller file can take more than predicted (a padded chunk): search again with the real figure.
            if (!fit.withinLimit || size <= limit) return last
            extra = size - fit.best.result.size
        }
        return SizedResult(last.bytes, SizeNote.STILL_LARGER)
    }

    /** The encoder of a decoded image: the platform or native codec, then the EXIF of the source. */
    private class BitmapEncoder(
        val source: ByteArray,
        val image: DecodedImage,
        val software: String,
        val removeLocation: Boolean,
        val keepHdr: Boolean,
    ) : Encoder {
        override fun encode(spec: EncodeSpec): ByteArray {
            val gainmap = image.gainmap
            return if (gainmap != null && Codec.writesGainmap(spec.format, true, keepHdr)) {
                // The platform embeds the colour space and writes its own gainmap XMP.
                Codec.encodeUltraHdr(image.bitmap, gainmap, spec.quality)
            } else {
                Codec.encode(image.bitmap, spec, Codec.iccFor(image.bitmap, image.icc), Codec.xmpToKeep(image.xmp, removeLocation))
            }
        }

        override fun commit(bytes: ByteArray, file: File): Long {
            file.writeBytes(bytes)
            Codec.copyExif(source, file, image.bitmap.width, image.bitmap.height, software, removeLocation)
            return file.length()
        }
    }
}
