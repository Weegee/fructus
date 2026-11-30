// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageFormatTest {
    private fun bytes(vararg parts: Any): ByteArray = parts.flatMap { p ->
        when (p) {
            is String -> p.toByteArray(Charsets.ISO_8859_1).toList()
            is Int -> listOf(p.toByte())
            else -> error("unsupported")
        }
    }.toByteArray()

    private fun ftyp(major: String, vararg compatible: String): ByteArray {
        val size = 16 + 4 * compatible.size
        return bytes(0, 0, 0, size, "ftyp", major, 0, 0, 0, 0, *compatible) + ByteArray(8)
    }

    @Test
    fun detectsTheFourFormatsFromMagicBytes() {
        assertEquals(ImageFormat.JPEG, ImageFormat.detect(bytes(0xFF, 0xD8, 0xFF, 0xE1, 0, 0)))
        assertEquals(ImageFormat.PNG, ImageFormat.detect(bytes(0x89, "PNG\r\n", 0x1A, "\n", 0, 0, 0, 13)))
        assertEquals(ImageFormat.WEBP, ImageFormat.detect(bytes("RIFF", 0, 0, 0, 0, "WEBPVP8 ")))
        assertEquals(ImageFormat.HEIF, ImageFormat.detect(ftyp("heic", "mif1", "heic")))
        assertEquals(ImageFormat.HEIF, ImageFormat.detect(ftyp("mif1", "heic")))
    }

    @Test
    fun rejectsAvifAndOtherFiles() {
        assertNull(ImageFormat.detect(ftyp("avif", "mif1", "miaf")))
        assertNull(ImageFormat.detect(ftyp("isom", "mp41")))
        assertNull(ImageFormat.detect(bytes("GIF89a")))
        assertNull(ImageFormat.detect(bytes("RIFF", 0, 0, 0, 0, "WAVE")))
        assertNull(ImageFormat.detect(ByteArray(0)))
        assertNull(ImageFormat.detect(bytes(0xFF, 0xD8)))
    }

    @Test
    fun heifIsSavedAsJpegAndOthersKeepTheirFormat() {
        assertEquals(ImageFormat.JPEG, ImageFormat.HEIF.exportFormat)
        for (f in listOf(ImageFormat.JPEG, ImageFormat.PNG, ImageFormat.WEBP)) assertEquals(f, f.exportFormat)
    }
}
