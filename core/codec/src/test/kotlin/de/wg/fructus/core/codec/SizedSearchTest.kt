// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random
import javax.imageio.ImageIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "Optimal" search of [SizedExport] with a fake encoder: it must search in memory, write the file once at the
 * end, and never leave a file larger than the original when a quality fits.
 */
class SizedSearchTest {
    private val dir: File = Files.createTempDirectory("sized-search").toFile().also { it.deleteOnExit() }

    /** An encoder whose size is a function of the spec, and whose "EXIF" adds [exif] bytes, more for small files when [padSmall]. */
    private class Fake(
        val sizeOf: (EncodeSpec) -> Int,
        val exif: Int = 300,
        val padSmall: Boolean = false,
        val bytesOf: ((EncodeSpec) -> ByteArray)? = null,
    ) : SizedExport.Encoder {
        val encoded = ArrayList<EncodeSpec>()
        val committed = ArrayList<Int>()

        override fun encode(spec: EncodeSpec): ByteArray {
            encoded += spec
            return bytesOf?.invoke(spec) ?: ByteArray(sizeOf(spec)) { 1 }
        }

        override fun commit(bytes: ByteArray, file: File): Long {
            committed += bytes.size
            // A metadata chunk of odd size gets a pad byte: the overhead is not exactly constant.
            val extra = exif + if (padSmall && bytes.size % 2 == 1) 1 else 0
            file.writeBytes(bytes + ByteArray(extra))
            return file.length()
        }
    }

    /** Lossy sizes grow by about 4.5 % a quality step, as real files do (the search guesses from that). */
    private fun jpegSize(spec: EncodeSpec) = (1000 * kotlin.math.exp(0.045 * spec.quality)).toInt() // q97 -> 78.8 kB

    /** The highest quality whose file, with 300 bytes of EXIF, fits [limit]. */
    private fun bestQuality(limit: Int) = (1..96).last { jpegSize(EncodeSpec(ImageFormat.JPEG, false, it)) + 300 <= limit }

    private fun run(
        fake: Fake, format: ImageFormat, limit: Int, losslessWebp: Boolean = false, quality: ExportQuality = ExportQuality.Optimal,
        keepOriginal: Boolean = false, source: ByteArray = ByteArray(limit) { 9 }, name: String = "out",
    ): Pair<SizedResult, File> {
        val target = File(dir, name + "." + format.extension)
        target.delete()
        return SizedExport.export(fake, source, format, quality, target, keepOriginal, losslessWebp) to target
    }

    private fun leftovers(target: File) = dir.listFiles()!!.filter { it.name.startsWith(target.name) && it != target }

    @Test
    fun aFileThatFitsIsWrittenOnceAndNothingIsSearched() {
        val fake = Fake(::jpegSize)
        val (result, target) = run(fake, ImageFormat.JPEG, limit = 100_000)
        assertEquals(SizeNote.NONE, result.note)
        assertEquals(1, fake.encoded.size)
        assertEquals(1, fake.committed.size)
        assertEquals(target.length(), result.bytes)
    }

    @Test
    fun theSearchEncodesInMemoryAndWritesTheFileOnce() {
        val fake = Fake(::jpegSize)
        val limit = 40_000
        val (result, target) = run(fake, ImageFormat.JPEG, limit)
        assertEquals(SizeNote.LOWERED, result.note)
        assertTrue("${result.bytes} <= $limit", result.bytes <= limit)
        assertEquals(result.bytes, target.length())
        // The first file, then the winner: every other attempt stayed in memory.
        assertEquals(2, fake.committed.size)
        assertTrue("several attempts: ${fake.encoded.size}", fake.encoded.size >= 3)
        assertTrue(leftovers(target).isEmpty())
        // The highest quality that fits, not just one that does.
        val q = bestQuality(limit)
        assertEquals(jpegSize(EncodeSpec(ImageFormat.JPEG, false, q)) + 300L, result.bytes)
    }

    @Test
    fun aQualityBelowTheVisibleFloorIsSaidSo() {
        val fake = Fake(::jpegSize)
        val (result, _) = run(fake, ImageFormat.JPEG, limit = 10_000)
        assertEquals(SizeNote.LOWERED_VISIBLY, result.note)
        assertTrue(result.bytes <= 10_000)
    }

    @Test
    fun whenNothingFitsTheSmallestFileIsKeptAndFlagged() {
        val fake = Fake(::jpegSize)
        val (result, target) = run(fake, ImageFormat.JPEG, limit = 1_000)
        assertEquals(SizeNote.STILL_LARGER, result.note)
        assertEquals(target.length(), result.bytes)
        assertTrue(leftovers(target).isEmpty())
        assertEquals(2, fake.committed.size)
    }

    @Test
    fun aPaddedMetadataChunkDoesNotLeaveAFileOverTheLimit() {
        // The first file has an even size and gets no pad byte; a candidate of odd size (even quality) gets one, so the
        // prediction is one byte short when a candidate fits exactly. The written file must still fit, by searching
        // again with the real figure.
        fun size(spec: EncodeSpec) = jpegSize(spec).let { base -> base - base % 2 + (if (spec.quality % 2 == 0) 1 else 0) }
        val fake = Fake(::size, padSmall = true)
        var searchedAgain = false
        for (q in 60..90 step 2) {
            val limit = size(EncodeSpec(ImageFormat.JPEG, false, q)) + 300
            fake.committed.clear()
            val (result, target) = run(fake, ImageFormat.JPEG, limit, name = "pad")
            assertTrue("limit $limit, got ${result.bytes}", result.bytes <= limit)
            assertEquals(result.bytes, target.length())
            if (fake.committed.size > 2) searchedAgain = true
        }
        assertTrue("some limit must have needed the second search", searchedAgain)
    }

    @Test
    fun aPngIsRepackedFromTheEncodedBytesWithoutEncodingAgain() {
        val image = BufferedImage(160, 120, BufferedImage.TYPE_INT_RGB)
        val random = Random(7)
        for (y in 0 until 120) for (x in 0 until 160) {
            val v = (x * 255 / 160 + random.nextInt(6)).coerceIn(0, 255)
            image.setRGB(x, y, (v shl 16) or ((y * 255 / 120) shl 8) or v)
        }
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val packed = Repack.recompressPng(png)
        assertTrue(packed.size < png.size)
        val fake = Fake({ 0 }, bytesOf = { png })
        val (result, target) = run(fake, ImageFormat.PNG, limit = packed.size + 300)
        assertEquals(SizeNote.NONE, result.note)
        assertEquals(1, fake.encoded.size)
        assertEquals(listOf(png.size, packed.size), fake.committed)
        assertTrue(result.bytes <= packed.size + 300)
        assertEquals(result.bytes, target.length())
    }

    @Test
    fun aPngThatCannotBePackedSmallerIsWrittenOnce() {
        val fake = Fake({ 5_000 })
        val (result, _) = run(fake, ImageFormat.PNG, limit = 100)
        assertEquals(SizeNote.STILL_LARGER, result.note)
        assertEquals(1, fake.committed.size)
        assertEquals(1, fake.encoded.size)
    }

    @Test
    fun aLossyWebpIsNeverEncodedLosslessly() {
        val fake = Fake({ if (it.lossless) 900_000 else jpegSize(it) })
        val (result, target) = run(fake, ImageFormat.WEBP, limit = 30_000, losslessWebp = false)
        assertTrue(fake.encoded.none { it.lossless })
        assertEquals(100, fake.encoded.first().quality)
        assertTrue(result.note == SizeNote.LOWERED || result.note == SizeNote.LOWERED_VISIBLY)
        assertTrue(result.bytes <= 30_000)
        assertEquals(2, fake.committed.size)
        assertTrue(leftovers(target).isEmpty())
    }

    @Test
    fun aLossyWebpThatFitsAtFullQualityIsWrittenOnce() {
        val fake = Fake({ if (it.lossless) 900_000 else jpegSize(it) })
        val (result, _) = run(fake, ImageFormat.WEBP, limit = 100_000, losslessWebp = false)
        assertEquals(SizeNote.NONE, result.note)
        assertEquals(1, fake.committed.size)
        assertFalse(fake.encoded.any { it.lossless })
    }

    @Test
    fun aLosslessWebpTriesTheSlowestLosslessEffortBeforeAnyLoss() {
        val fake = Fake({ if (it.lossless) (if (it.webpMethod == 6) 90_000 else 120_000) else jpegSize(it) })
        val (result, _) = run(fake, ImageFormat.WEBP, limit = 95_000, losslessWebp = true)
        assertEquals(SizeNote.NONE, result.note)
        assertEquals(listOf(true, true), fake.encoded.map { it.lossless })
        assertEquals(listOf(4, 6), fake.encoded.map { it.webpMethod })
        assertEquals(90_300L, result.bytes)
    }

    @Test
    fun aLosslessWebpFallsBackToLossyOnlyWhenBothLosslessTriesAreTooLarge() {
        val fake = Fake({ if (it.lossless) 200_000 else jpegSize(it) })
        val (result, target) = run(fake, ImageFormat.WEBP, limit = 30_000, losslessWebp = true)
        assertTrue(result.bytes <= 30_000)
        assertEquals(2, fake.encoded.count { it.lossless })
        // Two lossless files and the winner; the attempts between stayed in memory.
        assertEquals(3, fake.committed.size)
        assertTrue(leftovers(target).isEmpty())
    }

    @Test
    fun anUneditedImageIsCopiedByteForByteWithoutEncoding() {
        val fake = Fake(::jpegSize)
        val source = ByteArray(500) { it.toByte() }
        val (result, target) = run(fake, ImageFormat.JPEG, limit = 500, keepOriginal = true, source = source)
        assertEquals(SizeNote.KEPT_ORIGINAL, result.note)
        assertArrayEquals(source, target.readBytes())
        assertTrue(fake.encoded.isEmpty())
    }

    @Test
    fun smallerIsThePersonsChoiceAndNotSearched() {
        val fake = Fake(::jpegSize)
        val (result, _) = run(fake, ImageFormat.JPEG, limit = 100, quality = ExportQuality.Smaller(60))
        assertEquals(SizeNote.NONE, result.note)
        assertEquals(1, fake.encoded.size)
        assertEquals(60, fake.encoded.single().quality)
    }
}
