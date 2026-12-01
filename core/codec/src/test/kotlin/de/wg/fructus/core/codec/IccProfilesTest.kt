// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater

class IccProfilesTest {
    private val profile = IccProfiles.write(IccProfiles.DISPLAY_P3)

    private fun s15(b: ByteArray, at: Int) = ByteBuffer.wrap(b, at, 4).int / 65536.0

    private fun tag(b: ByteArray, sig: String): Int {
        val count = ByteBuffer.wrap(b, 128, 4).int
        for (i in 0 until count) {
            val at = 132 + 12 * i
            if (String(b, at, 4, Charsets.US_ASCII) == sig) return ByteBuffer.wrap(b, at + 4, 4).int
        }
        error("tag $sig missing")
    }

    @Test
    fun writtenProfileHasValidHeader() {
        assertEquals(profile.size, ByteBuffer.wrap(profile, 0, 4).int)
        assertEquals("mntrRGB XYZ ", String(profile, 12, 12, Charsets.US_ASCII))
        assertEquals("acsp", String(profile, 36, 4, Charsets.US_ASCII))
        assertEquals(0, profile.size % 4)
    }

    @Test
    fun displayP3ColorantsMatchTheReferenceProfile() {
        // Reference values from the D50-adapted Display P3 matrix (as in Apple's and skcms' profile).
        val r = tag(profile, "rXYZ"); val g = tag(profile, "gXYZ"); val b = tag(profile, "bXYZ")
        assertEquals(0.5151, s15(profile, r + 8), 0.002)
        assertEquals(0.2412, s15(profile, r + 12), 0.002)
        assertEquals(0.2920, s15(profile, g + 8), 0.002)
        assertEquals(0.6922, s15(profile, g + 12), 0.002)
        assertEquals(0.1571, s15(profile, b + 8), 0.002)
        assertEquals(0.7841, s15(profile, b + 16), 0.002)
        // Colorants add up to the D50 white point.
        assertEquals(0.9642, s15(profile, r + 8) + s15(profile, g + 8) + s15(profile, b + 8), 0.001)
        assertEquals(tag(profile, "rTRC"), tag(profile, "bTRC"))
    }

    private fun jpegWithIcc(icc: ByteArray, chunk: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        val parts = icc.toList().chunked(chunk)
        // Written out of order to check that the sequence numbers decide.
        parts.withIndex().reversed().forEach { (i, part) ->
            val len = 2 + 14 + part.size
            out.write(byteArrayOf(0xFF.toByte(), 0xE2.toByte(), (len shr 8).toByte(), len.toByte()))
            out.write("ICC_PROFILE\u0000".toByteArray(Charsets.ISO_8859_1))
            out.write(byteArrayOf((i + 1).toByte(), parts.size.toByte()))
            out.write(part.toByteArray())
        }
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 2))
        return out.toByteArray()
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val crc = CRC32().apply { update(type.toByteArray()); update(data) }.value
        return ByteBuffer.allocate(12 + data.size).putInt(data.size).put(type.toByteArray()).put(data)
            .putInt(crc.toInt()).array()
    }

    @Test
    fun extractsFromJpegPngWebpAndHeif() {
        assertArrayEquals(profile, IccProfiles.extract(jpegWithIcc(profile, 100)))

        val deflater = Deflater().apply { setInput(profile); finish() }
        val z = ByteArray(4096).let { it.copyOf(deflater.deflate(it)) }
        val png = byteArrayOf(0x89.toByte()) + "PNG\r\n\u001A\n".toByteArray() +
            pngChunk("IHDR", ByteArray(13)) + pngChunk("iCCP", "P3".toByteArray() + byteArrayOf(0, 0) + z) +
            pngChunk("IEND", ByteArray(0))
        assertArrayEquals(profile, IccProfiles.extract(png))

        val le = { v: Int -> byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()) }
        val vp8x = "VP8X".toByteArray() + le(10) + ByteArray(10)
        val iccp = "ICCP".toByteArray() + le(profile.size) + profile
        val webp = "RIFF".toByteArray() + le(4 + vp8x.size + iccp.size) + "WEBP".toByteArray() + vp8x + iccp
        assertArrayEquals(profile, IccProfiles.extract(webp))

        fun box(type: String, body: ByteArray) =
            ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
        val colr = box("colr", "prof".toByteArray() + profile)
        val meta = box("meta", ByteArray(4) + box("hdlr", ByteArray(24)) + box("iprp", box("ipco", box("ispe", ByteArray(12)) + colr)))
        val heif = box("ftyp", "heic".toByteArray() + ByteArray(4) + "mif1heic".toByteArray()) + meta
        assertArrayEquals(profile, IccProfiles.extract(heif))
    }

    private val pngSignature = byteArrayOf(0x89.toByte()) + "PNG\r\n\u001A\n".toByteArray()

    private fun le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())

    private fun box(type: String, body: ByteArray) =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()

    @Test(timeout = 5000)
    fun aPngChunkLengthThatStepsBackEndsTheSearch() {
        // Length 0xFFFFFFF4 is -12 as an Int: "i += 12 + len" would never move on.
        val png = pngSignature + ByteBuffer.allocate(4).putInt(0xFFFFFFF4.toInt()).array() + "tEXt".toByteArray() + ByteArray(16)
        assertNull(IccProfiles.extract(png))
    }

    @Test(timeout = 5000)
    fun aWebpChunkLengthThatStepsBackEndsTheSearch() {
        // Length F8 FF FF FF is -8 as an Int: "i += 8 + len" would never move on.
        val junk = "JUNK".toByteArray() + le(-8) + ByteArray(16)
        val webp = "RIFF".toByteArray() + le(4 + junk.size) + "WEBP".toByteArray() + junk
        assertNull(IccProfiles.extract(webp))
    }

    @Test(timeout = 5000)
    fun aHeifBoxSizeOfFourGigabytesEndsTheSearch() {
        // A 64-bit size of 2^32 is 0 as an Int: "i += size.toInt()" would never move on.
        val ftyp = box("ftyp", "heic".toByteArray() + ByteArray(4) + "mif1heic".toByteArray())
        val free = ByteBuffer.allocate(16).putInt(1).put("free".toByteArray()).putLong(1L shl 32).array()
        assertNull(IccProfiles.extract(ftyp + free))
    }

    @Test(timeout = 5000)
    fun anOversizedPngProfileIsRefused() {
        val deflater = Deflater().apply { setInput(ByteArray(8 shl 20)); finish() }
        val z = ByteArrayOutputStream().apply {
            val buf = ByteArray(65536)
            while (!deflater.finished()) write(buf, 0, deflater.deflate(buf))
        }.toByteArray()
        val png = pngSignature + pngChunk("IHDR", ByteArray(13)) +
            pngChunk("iCCP", "name".toByteArray() + byteArrayOf(0, 0) + z) + pngChunk("IEND", ByteArray(0))
        assertNull(IccProfiles.extract(png))
    }

    @Test
    fun returnsNullWithoutProfile() {
        assertNull(IccProfiles.extract(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0, 2)))
        assertNull(IccProfiles.extract("not an image".toByteArray()))
    }
}
