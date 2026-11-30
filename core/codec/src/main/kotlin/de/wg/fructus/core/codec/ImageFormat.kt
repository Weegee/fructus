// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import java.io.InputStream

/** The four source formats of Fructus. HEIF covers HEIC; it is read only. */
enum class ImageFormat(val mimeType: String, val extension: String, val supportsAlpha: Boolean) {
    JPEG("image/jpeg", "jpg", false),
    PNG("image/png", "png", true),
    WEBP("image/webp", "webp", true),
    HEIF("image/heif", "heic", false);

    /** Format a file of this format is saved as: the same, except HEIF becomes JPEG. */
    val exportFormat: ImageFormat
        get() = if (this == HEIF) JPEG else this

    companion object {
        /** Bytes [detect] needs at most. */
        const val HEADER_SIZE: Int = 32

        private val HEIF_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1")

        /**
         * Detects the format from the first bytes of a file, never from name or reported MIME type.
         * Returns null for anything else, including AVIF.
         */
        fun detect(header: ByteArray): ImageFormat? {
            fun at(i: Int) = if (i < header.size) header[i].toInt() and 0xFF else -1
            fun ascii(from: Int, text: String) =
                text.indices.all { at(from + it) == text[it].code }
            return when {
                at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> JPEG
                at(0) == 0x89 && ascii(1, "PNG\r\n\u001A\n") -> PNG
                ascii(0, "RIFF") && ascii(8, "WEBP") -> WEBP
                ascii(4, "ftyp") && isHeif(header, ::at) -> HEIF
                else -> null
            }
        }

        /** Reads up to [HEADER_SIZE] bytes from [input] and detects the format. */
        fun detect(input: InputStream): ImageFormat? = detect(input.readNBytes(HEADER_SIZE))

        private fun isHeif(header: ByteArray, at: (Int) -> Int): Boolean {
            val boxSize = (at(0) shl 24) or (at(1) shl 16) or (at(2) shl 8) or at(3)
            val end = minOf(header.size, if (boxSize >= 16) boxSize else header.size)
            val brands = buildList {
                add(8)  // major brand
                var i = 16  // compatible brands after the minor version
                while (i + 4 <= end) { add(i); i += 4 }
            }.map { String(header, it, minOf(4, header.size - it), Charsets.US_ASCII) }
            if (brands.first() == "avif" || brands.first() == "avis") return false
            return brands.any { it in HEIF_BRANDS }
        }
    }
}
