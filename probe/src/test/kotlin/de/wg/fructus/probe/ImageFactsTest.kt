// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFactsTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun ascii(text: String) = text.toByteArray(Charsets.ISO_8859_1)
    private fun be32(v: Int) = bytes(v ushr 24 and 0xFF, v ushr 16 and 0xFF, v ushr 8 and 0xFF, v and 0xFF)
    private fun le32(v: Int) = bytes(v and 0xFF, v ushr 8 and 0xFF, v ushr 16 and 0xFF, v ushr 24 and 0xFF)

    private fun jpegWithApp2(payload: String): ByteArray {
        val data = ascii(payload) + bytes(1, 2, 3)
        val length = data.size + 2
        return bytes(0xFF, 0xD8) + bytes(0xFF, 0xE2, length ushr 8, length and 0xFF) + data +
            bytes(0xFF, 0xDA, 0x00, 0x02) + bytes(0x00, 0xFF, 0xD9)
    }

    private val jpegPlain = bytes(0xFF, 0xD8) + bytes(0xFF, 0xE0, 0x00, 0x04, 0x00, 0x00) + bytes(0xFF, 0xDA, 0x00, 0x02)

    private fun pngChunk(type: String, data: ByteArray) = be32(data.size) + ascii(type) + data + be32(0)
    private val pngSignature = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private fun png(vararg chunks: ByteArray) = chunks.fold(pngSignature) { acc, c -> acc + c }

    private fun webpChunk(id: String, data: ByteArray): ByteArray {
        val padded = if (data.size % 2 == 1) data + bytes(0) else data
        return ascii(id) + le32(data.size) + padded
    }

    private fun webp(vararg chunks: ByteArray): ByteArray {
        val body = chunks.fold(ascii("WEBP")) { acc, c -> acc + c }
        return ascii("RIFF") + le32(body.size) + body
    }

    @Test
    fun formatOfRecognisesHeaders() {
        assertEquals("jpeg", ImageFacts.formatOf(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("png", ImageFacts.formatOf(pngSignature))
        assertEquals("webp", ImageFacts.formatOf(ascii("RIFF") + le32(4) + ascii("WEBP")))
        assertEquals("heif", ImageFacts.formatOf(bytes(0, 0, 0, 0x18) + ascii("ftypheic")))
        assertEquals("avif", ImageFacts.formatOf(bytes(0, 0, 0, 0x18) + ascii("ftypavif")))
        assertEquals("unknown", ImageFacts.formatOf(ascii("hello world!")))
        assertEquals("unknown", ImageFacts.formatOf(ByteArray(0)))
    }

    @Test
    fun heifBrandReadsMajorBrand() {
        assertEquals("heic", ImageFacts.heifBrand(bytes(0, 0, 0, 0x18) + ascii("ftypheic")))
        assertNull(ImageFacts.heifBrand(bytes(0xFF, 0xD8, 0xFF)))
    }

    @Test
    fun jpegIcc() {
        assertTrue(ImageFacts.hasIccProfile(jpegWithApp2("ICC_PROFILE\u0000")))
        assertFalse(ImageFacts.hasIccProfile(jpegPlain))
        assertFalse(ImageFacts.hasIccProfile(jpegWithApp2("MPF\u0000")))
    }

    @Test
    fun pngIcc() {
        assertTrue(ImageFacts.hasIccProfile(png(pngChunk("iCCP", ascii("p\u0000\u0000x")), pngChunk("IDAT", bytes(1)))))
        assertFalse(ImageFacts.hasIccProfile(png(pngChunk("IHDR", ByteArray(13)), pngChunk("IDAT", bytes(1)))))
        assertFalse(ImageFacts.hasIccProfile(png(pngChunk("IDAT", bytes(1)), pngChunk("iCCP", bytes(1)))))
    }

    @Test
    fun webpIcc() {
        assertTrue(ImageFacts.hasIccProfile(webp(webpChunk("VP8X", ByteArray(10)), webpChunk("ICCP", bytes(1, 2, 3)))))
        assertFalse(ImageFacts.hasIccProfile(webp(webpChunk("VP8X", ByteArray(10)), webpChunk("VP8L", bytes(1)))))
    }

    @Test
    fun truncatedDataGivesFalse() {
        val jpeg = jpegWithApp2("ICC_PROFILE\u0000")
        assertFalse(ImageFacts.hasIccProfile(jpeg.copyOf(8)))
        val p = png(pngChunk("IHDR", ByteArray(13)), pngChunk("iCCP", bytes(1)))
        assertFalse(ImageFacts.hasIccProfile(p.copyOf(20)))
        val w = webp(webpChunk("VP8X", ByteArray(10)), webpChunk("ICCP", bytes(1)))
        assertFalse(ImageFacts.hasIccProfile(w.copyOf(18)))
        assertFalse(ImageFacts.hasIccProfile(bytes(0xFF, 0xD8, 0xFF, 0xE2, 0xFF, 0xFF)))
    }

    @Test
    fun mpf() {
        assertTrue(ImageFacts.hasMpf(jpegWithApp2("MPF\u0000")))
        assertFalse(ImageFacts.hasMpf(jpegWithApp2("ICC_PROFILE\u0000")))
        assertFalse(ImageFacts.hasMpf(pngSignature))
    }

    @Test
    fun xmpMarkers() {
        val data = ascii("<x:xmpmeta hdrgm:Version=\"1.0\" GCamera:MotionPhoto=\"1\">")
        val markers = ImageFacts.xmpMarkers(data)
        assertTrue("hdrgm:" in markers)
        assertTrue("MotionPhoto" in markers)
        assertEquals(emptyList<String>(), ImageFacts.xmpMarkers(ascii("plain")))
    }

    @Test
    fun namePattern() {
        assertEquals("Screenshot_*.png", ImageFacts.namePattern("Screenshot_20261130-101500.png"))
        assertEquals("PXL_*.jpg", ImageFacts.namePattern("PXL_20261130_101500123.jpg"))
        assertEquals("IMG_*.heic", ImageFacts.namePattern("IMG_20261130_1.HEIC"))
        assertEquals("other.webp", ImageFacts.namePattern("foo.webp"))
        assertEquals("other", ImageFacts.namePattern("README"))
        assertEquals("unknown", ImageFacts.namePattern(null))
    }

    @Test
    fun uriKind() {
        assertEquals("picker", ImageFacts.uriKind("media", "/picker/0/com.android.providers.media.photopicker/media/1"))
        assertEquals("media", ImageFacts.uriKind("media", "/external/images/media/1"))
        assertEquals("document", ImageFacts.uriKind("com.android.externalstorage.documents", "/document/x"))
        assertEquals("fileprovider", ImageFacts.uriKind("io.ente.photos.flutter.share_provider", "/x"))
        assertEquals("other", ImageFacts.uriKind("example", "/x"))
    }

    @Test
    fun sha256() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ImageFacts.sha256Hex(ByteArray(0)),
        )
    }
}
