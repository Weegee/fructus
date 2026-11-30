// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import java.security.MessageDigest

/**
 * Header parsers and privacy-safe descriptions of images. Plain Kotlin without Android
 * classes, so the JVM tests can run it. Broken input never throws; it gives false or "unknown".
 */
object ImageFacts {
    private val HEIF_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1")
    private val AVIF_BRANDS = setOf("avif", "avis")
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val XMP_MARKERS = listOf("hdrgm:", "GCamera:MotionPhoto", "Camera:MotionPhoto", "MicroVideo", "MotionPhoto")

    fun formatOf(head: ByteArray): String = when {
        isJpeg(head) -> "jpeg"
        isPng(head) -> "png"
        isWebp(head) -> "webp"
        else -> when (heifBrand(head)) {
            null -> "unknown"
            in AVIF_BRANDS -> "avif"
            in HEIF_BRANDS -> "heif"
            else -> "unknown"
        }
    }

    fun heifBrand(head: ByteArray): String? {
        if (head.size < 12 || ascii(head, 4, 4) != "ftyp") return null
        return ascii(head, 8, 4)
    }

    fun hasIccProfile(bytes: ByteArray): Boolean = when {
        isJpeg(bytes) -> jpegHasApp2(bytes, "ICC_PROFILE\u0000")
        isPng(bytes) -> pngHasChunk(bytes, "iCCP")
        isWebp(bytes) -> webpHasChunk(bytes, "ICCP")
        else -> false
    }

    fun hasMpf(bytes: ByteArray): Boolean = isJpeg(bytes) && jpegHasApp2(bytes, "MPF\u0000")

    fun xmpMarkers(bytes: ByteArray): List<String> {
        val text = String(bytes, Charsets.ISO_8859_1)
        return XMP_MARKERS.filter { text.contains(it) }
    }

    fun namePattern(displayName: String?): String {
        if (displayName == null) return "unknown"
        val dot = displayName.lastIndexOf('.')
        val ext = if (dot >= 0 && dot < displayName.length - 1) displayName.substring(dot + 1).lowercase() else null
        val suffix = if (ext != null) ".$ext" else ""
        return when {
            Regex("^Screenshot_\\d{8}").containsMatchIn(displayName) -> "Screenshot_*$suffix"
            Regex("^PXL_\\d{8}").containsMatchIn(displayName) -> "PXL_*$suffix"
            Regex("^IMG[_-]\\d{8}").containsMatchIn(displayName) -> "IMG_*$suffix"
            else -> "other$suffix"
        }
    }

    fun uriKind(authority: String?, path: String?): String = when {
        authority == "media" && path?.startsWith("/picker") == true -> "picker"
        authority == "media" -> "media"
        authority?.contains("documents") == true -> "document"
        authority != null && (authority.endsWith("provider") || authority.endsWith("fileprovider") ||
            authority.contains(".provider")) -> "fileprovider"
        else -> "other"
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun isJpeg(b: ByteArray) =
        b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()

    private fun isPng(b: ByteArray) = b.size >= 8 && (0 until 8).all { b[it] == PNG_SIGNATURE[it] }

    private fun isWebp(b: ByteArray) = b.size >= 12 && ascii(b, 0, 4) == "RIFF" && ascii(b, 8, 4) == "WEBP"

    private fun ascii(b: ByteArray, offset: Int, length: Int): String? {
        if (offset < 0 || offset + length > b.size) return null
        return String(b, offset, length, Charsets.ISO_8859_1)
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

    private fun startsWith(b: ByteArray, offset: Int, end: Int, prefix: String): Boolean {
        if (offset + prefix.length > end || end > b.size) return false
        return ascii(b, offset, prefix.length) == prefix
    }

    /** Walks JPEG segments from offset 2 up to SOS and looks for an APP2 starting with [prefix]. */
    private fun jpegHasApp2(b: ByteArray, prefix: String): Boolean {
        var i = 2
        while (i + 4 <= b.size) {
            if (u8(b, i) != 0xFF) return false
            val marker = u8(b, i + 1)
            if (marker == 0xDA || marker == 0xD9) return false
            if (marker == 0x01 || marker in 0xD0..0xD7) { i += 2; continue }
            val length = (u8(b, i + 2) shl 8) or u8(b, i + 3)
            if (length < 2) return false
            val dataStart = i + 4
            val segmentEnd = i + 2 + length
            if (segmentEnd > b.size) return false
            if (marker == 0xE2 && startsWith(b, dataStart, segmentEnd, prefix)) return true
            i = segmentEnd
        }
        return false
    }

    /** Walks PNG chunks from offset 8 up to IDAT. */
    private fun pngHasChunk(b: ByteArray, type: String): Boolean {
        var i = 8
        while (i + 8 <= b.size) {
            val length = ((u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)).toLong()
            val chunkType = ascii(b, i + 4, 4) ?: return false
            if (chunkType == type) return true
            if (chunkType == "IDAT" || length < 0) return false
            val next = i.toLong() + 12 + length
            if (next > b.size) return false
            i = next.toInt()
        }
        return false
    }

    /** Walks WebP chunks from offset 12; chunk data is padded to an even length. */
    private fun webpHasChunk(b: ByteArray, fourCc: String): Boolean {
        var i = 12
        while (i + 8 <= b.size) {
            val id = ascii(b, i, 4) ?: return false
            if (id == fourCc) return true
            val length = (u8(b, i + 4) or (u8(b, i + 5) shl 8) or (u8(b, i + 6) shl 16) or (u8(b, i + 7) shl 24)).toLong() and 0xFFFFFFFFL
            val next = i.toLong() + 8 + length + (length and 1L)
            if (next > b.size) return false
            i = next.toInt()
        }
        return false
    }
}
