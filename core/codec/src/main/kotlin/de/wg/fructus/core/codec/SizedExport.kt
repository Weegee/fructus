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
 * formats differ. "Smaller" is the person's own choice and is not limited.
 */
object SizedExport {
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
        val spec = EncodeSpec.forExport(image.format, quality)
        val job = Job(source, image, target, software, removeLocation, keepHdr)
        if (quality != ExportQuality.Optimal || spec.format != image.format) {
            return SizedResult(job.write(spec, target), SizeNote.NONE)
        }
        val limit = source.size.toLong()
        if (unchanged && !removeLocation && (keepHdr || image.gainmap == null)) {
            target.writeBytes(source)
            return SizedResult(limit, SizeNote.KEPT_ORIGINAL)
        }
        val first = job.write(spec, target)
        if (first <= limit) return SizedResult(first, SizeNote.NONE)
        return when (spec.format) {
            ImageFormat.JPEG -> job.fitLossy(spec, limit, first, spec.quality)
            ImageFormat.PNG -> {
                val size = job.write(spec, target, repackPng = true)
                SizedResult(size, if (size <= limit) SizeNote.NONE else SizeNote.STILL_LARGER)
            }
            ImageFormat.WEBP -> {
                // A lossless original gets one more try at the slowest lossless effort before any loss.
                if (Repack.isLosslessWebp(source)) {
                    val size = job.write(spec.copy(quality = 100, webpMethod = 6), target)
                    if (size <= limit) return SizedResult(size, SizeNote.NONE)
                }
                job.fitLossy(spec.copy(lossless = false), limit, target.length(), 100)
            }
            ImageFormat.HEIF -> SizedResult(first, SizeNote.NONE)
        }
    }

    private class Job(
        val source: ByteArray,
        val image: DecodedImage,
        val target: File,
        val software: String,
        val removeLocation: Boolean,
        val keepHdr: Boolean,
    ) {
        /** Encodes with [spec] into [file] and copies the EXIF; returns the file size. */
        fun write(spec: EncodeSpec, file: File, repackPng: Boolean = false): Long {
            val gainmap = image.gainmap
            var bytes = if (gainmap != null && Codec.writesGainmap(spec.format, true, keepHdr)) {
                // The platform embeds the colour space and writes its own gainmap XMP.
                Codec.encodeUltraHdr(image.bitmap, gainmap, spec.quality)
            } else {
                Codec.encode(image.bitmap, spec, Codec.iccFor(image.bitmap, image.icc), Codec.xmpToKeep(image.xmp, removeLocation))
            }
            if (repackPng && spec.format == ImageFormat.PNG) bytes = Repack.recompressPng(bytes)
            file.writeBytes(bytes)
            Codec.copyExif(source, file, image.bitmap.width, image.bitmap.height, software, removeLocation)
            return file.length()
        }

        /** Lowers the quality of [spec] from [start] until the file is at most [limit] bytes; the best candidate ends up in [target]. */
        fun fitLossy(spec: EncodeSpec, limit: Long, firstBytes: Long, start: Int): SizedResult {
            val candidates = mutableListOf<File>()
            val fit = try {
                SizeCap.fit(
                    limit, start, firstBytes,
                    encode = { q ->
                        val file = File(target.parentFile, "${target.name}.q$q").also { candidates += it }
                        write(spec.copy(quality = q, chroma444 = q >= EncodeSpec.CHROMA_444_MIN_QUALITY), file)
                        file
                    },
                    sizeOf = { it.length() },
                )
            } catch (e: Throwable) {
                candidates.forEach { it.delete() }
                throw e
            }
            try {
                val best = fit.best.result
                if (!best.renameTo(target)) best.copyTo(target, overwrite = true)
            } finally {
                candidates.forEach { it.delete() }
            }
            val note = when {
                !fit.withinLimit -> SizeNote.STILL_LARGER
                fit.belowFloor -> SizeNote.LOWERED_VISIBLY
                else -> SizeNote.LOWERED
            }
            return SizedResult(target.length(), note)
        }
    }
}
