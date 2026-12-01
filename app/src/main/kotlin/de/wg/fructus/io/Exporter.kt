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
) {
    val mimeType: String get() = format.mimeType
}

/**
 * Export pipeline (PLAN 6.2, 6.7): decode the session copy at full resolution, render the edit
 * with the GPU, carry the HDR gainmap along, encode into the cache with EXIF from the source.
 */
class Exporter(private val cacheDir: File, private val software: String) {
    /**
     * [paramsFor] gives the render parameters for the decoded source size: the crop is whole pixels of it.
     * [render] runs them on the GL thread and returns the full-size output. Throws
     * [IOException] for anything that is not the person's fault to fix in the editor.
     */
    suspend fun export(
        sourceFile: File,
        sourceName: String,
        paramsFor: (ImageSize) -> RenderParams,
        options: ExportOptions,
        /** Base name of the file in the cache; a second export (size of the other choice) uses its own. */
        fileName: String = "export",
        render: suspend (Bitmap, RenderParams) -> Bitmap,
    ): ExportedFile {
        val bytes = sourceFile.readBytes()
        val decoded = try {
            Codec.decode(bytes)
        } catch (e: Exception) {
            throw IOException("cannot decode the session copy", e)
        }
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
        val dir = File(cacheDir, "export").apply { mkdirs() }
        val target = File(dir, "$fileName.${format.extension}")
        try {
            val size = Codec.export(bytes, image, options.quality, target, software, options.removeLocation, options.keepHdr)
            return ExportedFile(
                target, format, name, size,
                hasGainmap = Codec.writesGainmap(format, gainmap != null, options.keepHdr),
                canKeepHdr = Codec.writesGainmap(format, gainmap != null, keepHdr = true),
            )
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("encoding failed", e)
        } finally {
            output.recycle()
        }
    }

    /** [export] for parameters that do not depend on the source size. */
    suspend fun export(
        sourceFile: File,
        sourceName: String,
        params: RenderParams,
        options: ExportOptions,
        fileName: String = "export",
        render: suspend (Bitmap, RenderParams) -> Bitmap,
    ): ExportedFile = export(sourceFile, sourceName, { params }, options, fileName, render)

    companion object {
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
