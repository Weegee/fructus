// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import androidx.annotation.WorkerThread
import de.wg.fructus.core.codec.Codec
import de.wg.fructus.core.codec.DecodedImage
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.codec.SizeNote
import de.wg.fructus.core.codec.SizedExport
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.io.ExportNames
import de.wg.fructus.core.render.GainmapCarry
import de.wg.fructus.core.render.PixelSize
import de.wg.fructus.core.render.Primaries
import de.wg.fructus.core.render.RenderParams
import java.io.File
import java.io.IOException

/** What the person picked in "Format and size". */
data class ExportOptions(
    val quality: ExportQuality = ExportQuality.Optimal,
    val keepHdr: Boolean = true,
    val removeLocation: Boolean = false,
) {
    companion object {
        /** Proposed "Smaller" value until M4's quality search runs on the device (PLAN 6.7). */
        const val DEFAULT_SMALLER = 80
    }
}

/** One finished export in the cache; every target writes exactly these bytes. */
data class ExportedFile(
    val file: File,
    val format: ImageFormat,
    /** File name for targets: the source's base name with the export extension. */
    val name: String,
    val bytes: Long,
    val hasGainmap: Boolean,
    /** The source has a gainmap this format can keep ("Keep HDR" makes sense). */
    val canKeepHdr: Boolean,
    /** What the rule "Optimal is never larger than the original" did to this file. */
    val note: SizeNote = SizeNote.NONE,
) {
    val mimeType: String get() = format.mimeType
}

/**
 * Export pipeline (PLAN 6.2, 6.7): decode the session copy at full resolution, render the edit
 * with the GPU, carry the HDR gainmap along, encode into the cache with EXIF from the source.
 */
class Exporter(
    private val cacheDir: File,
    private val software: String,
    /** Native memory the phone can give right now, or null when unknown; a full-size decode checks it first. */
    private val availableBytes: () -> Long? = { null },
) {
    /**
     * [paramsFor] gives the render parameters for the decoded source size: the crop is whole pixels of it.
     * [render] runs them on the GL thread and returns the full-size output. [unchanged] says the edit is the
     * identity, so "Optimal" may hand back the original file. Throws [ImageFailure] with the reason for
     * anything that is not the person's fault to fix in the editor.
     */
    suspend fun export(
        sourceFile: File,
        sourceName: String,
        paramsFor: (ImageSize) -> RenderParams,
        options: ExportOptions,
        /** Base name of the file in the cache; a second export (size of the other choice) uses its own. */
        fileName: String = "export",
        unchanged: Boolean = false,
        render: suspend (Bitmap, RenderParams) -> Bitmap,
    ): ExportedFile = try {
        run(sourceFile, sourceName, paramsFor, options, fileName, unchanged, render)
    } catch (e: ImageFailure) {
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        throw ImageFailure(Failures.kindOf(e), e)
    }

    private suspend fun run(
        sourceFile: File,
        sourceName: String,
        paramsFor: (ImageSize) -> RenderParams,
        options: ExportOptions,
        fileName: String,
        unchanged: Boolean,
        render: suspend (Bitmap, RenderParams) -> Bitmap,
    ): ExportedFile {
        val dir = File(cacheDir, "export").apply { mkdirs() }
        // The encoded file and its candidates need about the size of the source twice; refuse early with a clear reason.
        if (dir.usableSpace < sourceFile.length() * 2 + MIN_FREE) throw ImageFailure(FailureKind.SPACE, null)
        val bytes = sourceFile.readBytes()
        keepOriginal(bytes, sourceName, options, fileName, dir, unchanged)?.let { return it }
        val decoded = Codec.decode(bytes, availableBytes = availableBytes())
        val space = decoded.bitmap.colorSpace
        val params = paramsFor(ImageSize(decoded.width, decoded.height)).copy(primaries = Primaries.of(space))
        val output = try {
            render(decoded.bitmap, params)
        } finally {
            decoded.bitmap.recycle()
        }
        // The shaders keep the source's encoding; the output bitmap must say which space it is in.
        if (space is ColorSpace.Rgb && !space.isSrgb) output.setColorSpace(space)
        val gainmap = decoded.gainmap?.let { GainmapCarry.carry(it, PixelSize(decoded.width, decoded.height), params) }
        val image = DecodedImage(output, decoded.format, output.width, output.height, decoded.icc, decoded.xmp, gainmap)
        val format = decoded.format.exportFormat
        val name = ExportNames.forExport(sourceName, format.extension)
        val target = File(dir, "$fileName.${format.extension}")
        try {
            val result = SizedExport.export(bytes, image, options.quality, target, software, options.removeLocation, options.keepHdr, unchanged)
            return ExportedFile(
                target, format, name, result.bytes,
                hasGainmap = if (result.note == SizeNote.KEPT_ORIGINAL) gainmap != null
                else Codec.writesGainmap(format, gainmap != null, options.keepHdr),
                canKeepHdr = Codec.writesGainmap(format, gainmap != null, keepHdr = true),
                note = result.note,
            )
        } finally {
            output.recycle()
        }
    }

    /**
     * Nothing was edited and "Optimal" is asked for: the export is the original file, so there is nothing to
     * decode or render, which also spares a 50 MP photo its memory. Null when this does not apply.
     */
    private fun keepOriginal(bytes: ByteArray, sourceName: String, options: ExportOptions, fileName: String, dir: File, unchanged: Boolean): ExportedFile? {
        if (!unchanged || options.quality != ExportQuality.Optimal || !options.keepHdr) return null
        if (options.removeLocation && Codec.mentionsLocation(bytes)) return null
        val format = ImageFormat.detect(bytes)?.takeIf { it == it.exportFormat } ?: return null
        val target = File(dir, "$fileName.${format.extension}")
        target.writeBytes(bytes)
        val hdr = format == ImageFormat.JPEG && SizedExport.hasGainmapMarker(bytes)
        return ExportedFile(target, format, ExportNames.forExport(sourceName, format.extension), bytes.size.toLong(),
            hasGainmap = hdr, canKeepHdr = hdr, note = SizeNote.KEPT_ORIGINAL)
    }

    /** [export] for parameters that do not depend on the source size. */
    suspend fun export(
        sourceFile: File,
        sourceName: String,
        params: RenderParams,
        options: ExportOptions,
        fileName: String = "export",
        render: suspend (Bitmap, RenderParams) -> Bitmap,
    ): ExportedFile = export(sourceFile, sourceName, { params }, options, fileName, render = render)

    companion object {
        /** Free space kept beyond the files of one export, in bytes. */
        private const val MIN_FREE = 32L shl 20

        /** The check of safe replace: the export decodes. */
        @WorkerThread
        fun decodes(file: File): Boolean = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // A small decode reads the whole stream but needs little memory.
                decoder.setTargetSize(maxOf(1, info.size.width / 8), maxOf(1, info.size.height / 8))
            }.recycle()
            true
        } catch (e: Exception) {
            false
        }
    }
}
