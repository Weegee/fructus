// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/** A decoded source: upright pixels in the source's colour space, plus what export needs. */
class DecodedImage(
    val bitmap: Bitmap,
    val format: ImageFormat,
    /** Pixel size of the full image, upright. */
    val width: Int,
    val height: Int,
    /** Embedded ICC profile of the source, if any. */
    val icc: ByteArray?,
    /** XMP packet of the source, if any. */
    val xmp: ByteArray?,
    /**
     * HDR gainmap of an Ultra HDR source, if any. After an edit it must already carry the same
     * geometry (core/render `GainmapCarry`); export writes it as it is.
     */
    val gainmap: Gainmap? = null,
)

/** Thrown for files that are not one of the four formats. Too large images throw [ImageTooLargeException]. */
class UnsupportedImageException(message: String) : Exception(message)

/** Decoding, encoding and metadata transfer for exports. */
object Codec {
    /** Largest accepted image (pixels); guards against decompression bombs. */
    const val MAX_PIXELS: Long = 120_000_000

    /**
     * Decodes [bytes] upright with ImageDecoder (EXIF orientation applied) into a software
     * ARGB_8888 bitmap. [maxLongEdge] scales the result down for previews. A full-size decode
     * ([maxLongEdge] null) also checks the memory the phone can give ([availableBytes], null skips
     * the check); an image that does not fit throws [ImageTooLargeException] before it allocates.
     */
    fun decode(bytes: ByteArray, maxLongEdge: Int? = null, availableBytes: Long? = null): DecodedImage {
        val format = ImageFormat.detect(bytes)
            ?: throw UnsupportedImageException("not a JPEG, PNG, WebP or HEIF file")
        var fullWidth = 0
        var fullHeight = 0
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            fullWidth = info.size.width
            fullHeight = info.size.height
            if (maxLongEdge == null) ImageLimits.requireExportFits(fullWidth, fullHeight, availableBytes, format)
            else if (ImageLimits.tooManyPixels(fullWidth, fullHeight)) throw ImageTooLargeException(fullWidth, fullHeight)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
            if (maxLongEdge != null && max(fullWidth, fullHeight) > maxLongEdge) {
                val scale = maxLongEdge.toDouble() / max(fullWidth, fullHeight)
                decoder.setTargetSize((fullWidth * scale).roundToInt(), (fullHeight * scale).roundToInt())
            }
        }
        // Taken before the copy below, which need not keep it.
        val gainmap = bitmap.gainmap
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else
            bitmap.copy(Bitmap.Config.ARGB_8888, false).also { bitmap.recycle() }
        val xmp = runCatching {
            ExifInterface(bytes.inputStream()).getAttributeBytes(ExifInterface.TAG_XMP)
        }.getOrNull()
        return DecodedImage(argb, format, fullWidth, fullHeight, IccProfiles.extract(bytes), xmp, gainmap)
    }

    /**
     * ICC profile to embed for [bitmap]: none for sRGB, the source profile when the pixels
     * stayed in the source's colour space, else one written for Display P3.
     */
    fun iccFor(bitmap: Bitmap, sourceIcc: ByteArray?): ByteArray? {
        val space = bitmap.colorSpace ?: return null
        if (space.isSrgb) return null
        if (sourceIcc != null) return sourceIcc
        if (space == ColorSpace.get(ColorSpace.Named.DISPLAY_P3)) return IccProfiles.write(IccProfiles.DISPLAY_P3)
        val rgb = space as? ColorSpace.Rgb ?: return null
        val t = rgb.transferParameters ?: return null
        if (t.e != 0.0 || t.f != 0.0) return null
        val wp = rgb.whitePoint
        return IccProfiles.write(
            IccProfiles.RgbSpace(
                rgb.name,
                rgb.getPrimaries().map { it.toDouble() }.toDoubleArray(),
                doubleArrayOf(wp[0].toDouble(), wp[1].toDouble()),
                doubleArrayOf(t.g, t.a, t.b, t.c, t.d, 0.0, 0.0),
            ),
        )
    }

    /**
     * XMP to carry over. Packets that describe a gainmap are dropped: the gainmap path writes
     * its own, and without a gainmap the file would claim one it does not have. With [removeLocation]
     * a packet that names a GPS field is dropped whole: nothing of the place may stay, and editing
     * the packet could miss a spelling.
     */
    fun xmpToKeep(xmp: ByteArray?, removeLocation: Boolean = false): ByteArray? {
        if (xmp == null) return null
        val text = String(xmp, Charsets.UTF_8)
        if ("hdrgm:" in text || "GContainer" in text) return null
        if (removeLocation && "GPS" in text) return null
        return xmp
    }

    /** Encodes [bitmap] with [spec], embedding [icc] and [xmp] where the format allows. */
    fun encode(bitmap: Bitmap, spec: EncodeSpec, icc: ByteArray?, xmp: ByteArray?): ByteArray = when (spec.format) {
        ImageFormat.JPEG -> NativeCodec.encodeJpeg(bitmap, spec.quality, spec.chroma444, spec.progressive, icc, xmp)
        ImageFormat.WEBP -> NativeCodec.encodeWebp(
            bitmap, spec.lossless, spec.quality, spec.webpMethod, exact = spec.lossless, icc = icc, xmp = xmp,
        )
        // The platform PNG encoder embeds the bitmap's colour space itself.
        ImageFormat.PNG -> ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        ImageFormat.HEIF -> throw UnsupportedImageException("HEIF export is not supported")
    }

    /**
     * Whether an export of [format] with [hasGainmap] writes the gainmap: only for JPEG and only
     * while "Keep HDR" ([keepHdr]) is on. WebP and PNG have no gainmap in Android's encoders.
     */
    fun writesGainmap(format: ImageFormat, hasGainmap: Boolean, keepHdr: Boolean): Boolean =
        hasGainmap && keepHdr && format == ImageFormat.JPEG

    /**
     * Ultra HDR JPEG through the platform: `Bitmap.compress` writes the main image, the gainmap
     * and their metadata (XMP hdrgm and ISO 21496-1). The main image then comes from the
     * platform encoder (4:2:0) instead of jpegli; docs/development/hdr-gainmap.md says why.
     */
    fun encodeUltraHdr(bitmap: Bitmap, gainmap: Gainmap, quality: Int): ByteArray {
        // Set on the bitmap only for this call; a copy would double the memory at 50 MP.
        val before = bitmap.gainmap
        bitmap.gainmap = gainmap
        try {
            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "the platform JPEG encoder failed" }
            return out.toByteArray()
        } finally {
            bitmap.gainmap = before
        }
    }

    /** Whether the EXIF of [source] holds a usable location ("Remove location" then matters). */
    fun hasLocation(source: ByteArray): Boolean = runCatching {
        ExifInterface(source.inputStream()).latLong?.let { !isZero(it) } ?: false
    }.getOrDefault(false)

    /**
     * Whether Android hid the location of [source]: MediaStore zeroes the GPS values for apps
     * without ACCESS_MEDIA_LOCATION but keeps the tags, so they read as 0° 0°. Writing such bytes
     * over the original would destroy its location.
     */
    fun locationHidden(source: ByteArray): Boolean = runCatching {
        val exif = ExifInterface(source.inputStream())
        exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null && exif.latLong.let { it == null || isZero(it) }
    }.getOrDefault(false)

    /**
     * Whether [source] says anything about a place: a GPS field in EXIF, also one Android zeroed, or one in XMP. Only
     * then does "Remove location" need a new file. A file whose EXIF cannot be read counts as one that does.
     */
    fun mentionsLocation(source: ByteArray): Boolean = runCatching {
        val exif = ExifInterface(source.inputStream())
        ALL_TAGS.any { it.startsWith("GPS") && exif.getAttribute(it) != null } ||
            exif.getAttribute(ExifInterface.TAG_XMP)?.contains("GPS") == true || contains(source, "GPSL".toByteArray())
    }.getOrDefault(true)

    private fun contains(bytes: ByteArray, part: ByteArray): Boolean =
        (0..bytes.size - part.size).any { i -> part.indices.all { bytes[i + it] == part[it] } }

    /** 0° 0° lies in the open sea; a photo there is far less likely than a hidden location. */
    private fun isZero(latLong: DoubleArray) = latLong[0] == 0.0 && latLong[1] == 0.0

    /** EXIF tags that export sets anew or drops instead of copying. */
    private val NOT_COPIED = setOf(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH,
        ExifInterface.TAG_PIXEL_X_DIMENSION, ExifInterface.TAG_PIXEL_Y_DIMENSION,
        ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT, ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
        ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH, ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
        ExifInterface.TAG_THUMBNAIL_ORIENTATION, ExifInterface.TAG_XMP,
        ExifInterface.TAG_STRIP_OFFSETS, ExifInterface.TAG_STRIP_BYTE_COUNTS,
        ExifInterface.TAG_ROWS_PER_STRIP, ExifInterface.TAG_COMPRESSION,
        ExifInterface.TAG_BITS_PER_SAMPLE, ExifInterface.TAG_SAMPLES_PER_PIXEL,
        ExifInterface.TAG_PHOTOMETRIC_INTERPRETATION, ExifInterface.TAG_PLANAR_CONFIGURATION,
        ExifInterface.TAG_Y_CB_CR_SUB_SAMPLING, ExifInterface.TAG_Y_CB_CR_POSITIONING,
        ExifInterface.TAG_SOFTWARE,
    )

    /** All EXIF tag names ExifInterface knows, read from its TAG_ constants. */
    private val ALL_TAGS: List<String> by lazy {
        ExifInterface::class.java.fields
            .filter { it.name.startsWith("TAG_") && it.type == String::class.java && java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .mapNotNull { it.get(null) as? String }
            .distinct()
    }

    /**
     * Copies EXIF from [source] into the encoded file [target] (JPEG, PNG or WebP): everything
     * except orientation, pixel size and thumbnail, which are set anew. [removeLocation] drops
     * the GPS fields. [software] names Fructus with its version.
     */
    fun copyExif(source: ByteArray, target: File, width: Int, height: Int, software: String, removeLocation: Boolean = false) {
        val from = runCatching { ExifInterface(source.inputStream()) }.getOrNull()
        val to = ExifInterface(target)
        if (from != null) {
            // A location Android hid (all zero) is dropped rather than written as a wrong one.
            val dropGps = removeLocation || from.latLong.let { it == null || isZero(it) }
            for (tag in ALL_TAGS) {
                if (tag in NOT_COPIED) continue
                if (dropGps && tag.startsWith("GPS")) continue
                from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
            }
        }
        to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        to.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
        to.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
        to.setAttribute(ExifInterface.TAG_SOFTWARE, software)
        to.saveAttributes()
    }

    /**
     * Full export of [image] (already edited pixels) to [target]: encode, then EXIF from
     * [source]. [keepHdr] writes the gainmap of an Ultra HDR JPEG ([writesGainmap]); off, the
     * export is SDR only. Returns the number of bytes written.
     */
    fun export(
        source: ByteArray,
        image: DecodedImage,
        quality: ExportQuality,
        target: File,
        software: String,
        removeLocation: Boolean = false,
        keepHdr: Boolean = true,
    ): Long {
        val spec = EncodeSpec.forExport(image.format, quality)
        val gainmap = image.gainmap
        val bytes = if (gainmap != null && writesGainmap(spec.format, true, keepHdr)) {
            // The platform embeds the colour space and writes its own gainmap XMP.
            encodeUltraHdr(image.bitmap, gainmap, spec.quality)
        } else {
            encode(image.bitmap, spec, iccFor(image.bitmap, image.icc), xmpToKeep(image.xmp, removeLocation))
        }
        target.writeBytes(bytes)
        copyExif(source, target, image.bitmap.width, image.bitmap.height, software, removeLocation)
        return target.length()
    }
}
