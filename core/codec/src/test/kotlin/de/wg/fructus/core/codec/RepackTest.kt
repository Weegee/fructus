// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import javax.imageio.ImageIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RepackTest {
    private fun png(w: Int, h: Int): ByteArray {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val random = Random(7)
        for (y in 0 until h) for (x in 0 until w) {
            // Smooth with a little noise: compressible, but not trivially.
            val v = (x * 255 / w + random.nextInt(6)).coerceIn(0, 255)
            image.setRGB(x, y, (v shl 16) or ((y * 255 / h) shl 8) or v)
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    @Test
    fun recompressedPngHasTheSamePixels() {
        val original = png(160, 120)
        val repacked = Repack.recompressPng(original)
        assertTrue("${repacked.size} < ${original.size}", repacked.size < original.size)
        val a = ImageIO.read(ByteArrayInputStream(original))
        val b = ImageIO.read(ByteArrayInputStream(repacked))
        for (y in 0 until a.height) for (x in 0 until a.width) assertEquals(a.getRGB(x, y), b.getRGB(x, y))
    }

    @Test
    fun otherChunksSurvive() {
        val original = png(64, 64)
        val repacked = Repack.recompressPng(original)
        fun types(b: ByteArray): List<String> {
            val result = mutableListOf<String>()
            var pos = 8
            while (pos + 12 <= b.size) {
                val len = ByteBuffer.wrap(b, pos, 4).int
                result += String(b, pos + 4, 4, Charsets.ISO_8859_1)
                pos += 12 + len
            }
            return result
        }
        assertEquals(types(original).filter { it != "IDAT" }, types(repacked).filter { it != "IDAT" })
        assertEquals(1, types(repacked).count { it == "IDAT" })
    }

    @Test
    fun notAPngComesBackUnchanged() {
        val junk = ByteArray(100) { it.toByte() }
        assertSame(junk, Repack.recompressPng(junk))
        val truncated = png(32, 32).copyOf(60)
        assertSame(truncated, Repack.recompressPng(truncated))
    }

    @Test
    fun alreadyPackedPngIsNotMadeLarger() {
        val once = Repack.recompressPng(png(96, 96))
        val twice = Repack.recompressPng(once)
        assertTrue(twice.size <= once.size)
        assertArrayEquals(once.copyOf(8), twice.copyOf(8))
    }

    private fun riff(vararg chunks: Pair<String, Int>): ByteArray {
        val body = ByteArrayOutputStream()
        for ((tag, size) in chunks) {
            body.write(tag.toByteArray(Charsets.ISO_8859_1))
            body.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(size).array())
            body.write(ByteArray(size + (size and 1)))
        }
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray())
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4 + body.size()).array())
        out.write("WEBP".toByteArray())
        out.write(body.toByteArray())
        return out.toByteArray()
    }

    @Test
    fun tellsLossyFromLosslessWebp() {
        assertTrue(Repack.isLosslessWebp(riff("VP8L" to 20)))
        assertFalse(Repack.isLosslessWebp(riff("VP8 " to 21)))
        // Extended format: the image chunk comes after the header; an alpha plane is still lossy.
        assertTrue(Repack.isLosslessWebp(riff("VP8X" to 10, "ICCP" to 5, "VP8L" to 12)))
        assertFalse(Repack.isLosslessWebp(riff("VP8X" to 10, "ALPH" to 7, "VP8 " to 12)))
        assertFalse(Repack.isLosslessWebp(ByteArray(5)))
        assertFalse(Repack.isLosslessWebp("RIFF0000WEBP".toByteArray()))
    }
}
