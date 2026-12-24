// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.graphics.Bitmap
import de.wg.fructus.core.codec.DecodedImage
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.codec.Repack
import de.wg.fructus.core.codec.SizeNote
import de.wg.fructus.core.codec.SizedExport
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import androidx.exifinterface.media.ExifInterface
import de.wg.fructus.core.codec.Codec
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * "Optimal is never larger than the original" for the formats whose encoder runs on the JVM (PNG); the JPEG
 * and WebP searches use the native encoders and run in `core/codec` device tests.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SizedExportTest {
    private val dir: File = Files.createTempDirectory("sized").toFile().also { it.deleteOnExit() }

    private fun bitmap(size: Int): Bitmap {
        val random = Random(3)
        val pixels = IntArray(size * size) { 0xFF000000.toInt() or (random.nextInt(40) * 0x010101) + (it % size) }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun image(b: Bitmap) = DecodedImage(b, ImageFormat.PNG, b.width, b.height, icc = null, xmp = null)

    @Test
    fun anUneditedImageComesBackAsTheOriginalBytes() {
        val b = bitmap(64)
        val source = png(b)
        val target = File(dir, "kept.png")
        val result = SizedExport.export(source, image(b), ExportQuality.Optimal, target, "Fructus test", unchanged = true)
        assertEquals(SizeNote.KEPT_ORIGINAL, result.note)
        assertArrayEquals(source, target.readBytes())
        assertEquals(source.size.toLong(), result.bytes)
    }

    @Test
    fun removingTheLocationMeansANewFileEvenWithoutEdits() {
        val b = bitmap(64)
        val target = File(dir, "nolocation.png")
        val located = File(dir, "located.png").apply { writeBytes(png(b)) }
        ExifInterface(located).apply { setLatLong(52.5, 13.4); saveAttributes() }
        val result = SizedExport.export(located.readBytes(), image(b), ExportQuality.Optimal, target, "Fructus test", removeLocation = true, unchanged = true)
        assertTrue(result.note != SizeNote.KEPT_ORIGINAL)
        assertFalse(Codec.mentionsLocation(target.readBytes()))
    }

    /** "Remove location" can be on for every photo: one that names no place still comes back as it was. */
    @Test
    fun withoutALocationThereIsNothingToRemove() {
        val b = bitmap(64)
        val source = png(b)
        val target = File(dir, "nothing.png")
        val result = SizedExport.export(source, image(b), ExportQuality.Optimal, target, "Fructus test", removeLocation = true, unchanged = true)
        assertEquals(SizeNote.KEPT_ORIGINAL, result.note)
        assertArrayEquals(source, target.readBytes())
    }

    @Test
    fun aPngLargerThanTheOriginalIsDeflatedHarderOrSaidSo() {
        val b = bitmap(96)
        val plain = png(b)
        val packed = Repack.recompressPng(plain)
        assumeTrue("the platform encoder already packs at level 9", packed.size < plain.size)
        // An original exactly as large as the harder-packed export: the first encode is too large, the repack fits.
        val source = ByteArray(packed.size + 400) // EXIF and the Software tag add bytes to the export
        val target = File(dir, "fits.png")
        val result = SizedExport.export(source, image(b), ExportQuality.Optimal, target, "Fructus test")
        assertEquals(SizeNote.NONE, result.note)
        assertTrue("${result.bytes} <= ${source.size}", result.bytes <= source.size)
    }

    @Test
    fun aPngThatCannotGetSmallerIsFlaggedNotHidden() {
        val b = bitmap(96)
        val source = ByteArray(100) // far below any PNG of 96 x 96 pixels
        val target = File(dir, "larger.png")
        val result = SizedExport.export(source, image(b), ExportQuality.Optimal, target, "Fructus test")
        assertEquals(SizeNote.STILL_LARGER, result.note)
        assertTrue(result.bytes > source.size)
    }

    @Test
    fun smallerIsThePersonsChoiceAndNotCapped() {
        val b = bitmap(64)
        val target = File(dir, "smaller.png")
        val result = SizedExport.export(ByteArray(100), image(b), ExportQuality.Smaller(50), target, "Fructus test")
        // PNG has no lossy mode, so Smaller stays lossless and larger than this tiny "original": no cap applies.
        assertEquals(SizeNote.NONE, result.note)
    }

    @Test
    fun theGainmapMarkerIsFoundInTheHeaderOnly() {
        val withMarker = ByteArray(1000).also { "hdrgm:Version=\"1.0\"".toByteArray().copyInto(it, 100) }
        assertTrue(SizedExport.hasGainmapMarker(withMarker))
        val late = ByteArray(2_000_000).also { "hdrgm:".toByteArray().copyInto(it, 1_500_000) }
        assertTrue(!SizedExport.hasGainmapMarker(late))
        assertTrue(!SizedExport.hasGainmapMarker(ByteArray(3)))
    }
}
