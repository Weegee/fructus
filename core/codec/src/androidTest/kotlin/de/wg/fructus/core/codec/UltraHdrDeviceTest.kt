// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * T-HDR-1, device part: an Ultra HDR JPEG keeps a valid gainmap through decode, crop and export
 * with EXIF. The exports land in the test app's external cache (fructus-codec/hdr-*.jpg) for the
 * independent reader on the build machine.
 */
@RunWith(AndroidJUnit4::class)
class UltraHdrDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val outDir = File(context.externalCacheDir, "fructus-codec").apply { mkdirs() }

    /** A 1200 x 900 Ultra HDR JPEG written by the platform, gainmap at quarter resolution. */
    private fun ultraHdrSource(): ByteArray {
        val image = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        image.setPixels(IntArray(1200 * 900) { i -> Color.rgb(i % 1200 * 255 / 1200, i / 1200 * 255 / 900, 128) }, 0, 1200, 0, 0, 1200, 900)
        val contents = Bitmap.createBitmap(300, 225, Bitmap.Config.ALPHA_8)
        contents.setPixels(IntArray(300 * 225) { i -> Color.argb(i % 300 * 255 / 300, 0, 0, 0) }, 0, 300, 0, 0, 300, 225)
        image.gainmap = Gainmap(contents).apply {
            setRatioMax(4f, 4f, 4f)
            setDisplayRatioForFullHdr(4f)
        }
        return ByteArrayOutputStream().also { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }.toByteArray()
    }

    private fun decodeWithGainmap(bytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    @Test
    fun decodeKeepsTheGainmap() {
        val decoded = Codec.decode(ultraHdrSource())
        assertNotNull(decoded.gainmap)
        val gainmap = decoded.gainmap!!
        assertEquals(300, gainmap.gainmapContents.width)
        assertEquals(225, gainmap.gainmapContents.height)
        assertArrayEquals(floatArrayOf(4f, 4f, 4f), gainmap.ratioMax, 0.05f)
    }

    @Test
    fun croppedExportWithExifIsUltraHdr() {
        val source = ultraHdrSource()
        val decoded = Codec.decode(source)
        val gainmap = decoded.gainmap!!
        // Crop the left half as the render core would: image and gainmap alike.
        val image = Bitmap.createBitmap(decoded.bitmap, 0, 0, 600, 900)
        val gm = Gainmap(gainmap, Bitmap.createBitmap(gainmap.gainmapContents, 0, 0, 150, 225))
        val edited = DecodedImage(image, decoded.format, 600, 900, decoded.icc, decoded.xmp, gm)
        for (quality in listOf(ExportQuality.Optimal, ExportQuality.Smaller(80))) {
            val target = File(outDir, "hdr-crop-${if (quality == ExportQuality.Optimal) "optimal" else "q80"}.jpg")
            Codec.export(source, edited, quality, target, "Fructus test")
            val bytes = target.readBytes()
            val back = decodeWithGainmap(bytes)
            assertEquals(600, back.width)
            assertEquals(900, back.height)
            assertNotNull(back.gainmap)
            val contents = back.gainmap!!.gainmapContents
            assertEquals(150, contents.width)
            assertEquals(225, contents.height)
            assertArrayEquals(floatArrayOf(4f, 4f, 4f), back.gainmap!!.ratioMax, 0.05f)
            val text = String(bytes, Charsets.ISO_8859_1)
            assertTrue("XMP hdrgm", "hdrgm" in text)
            assertEquals("Fructus test", ExifInterface(target).getAttribute(ExifInterface.TAG_SOFTWARE))
        }
    }

    @Test
    fun keepHdrOffExportsSdrWithJpegli() {
        val source = ultraHdrSource()
        val decoded = Codec.decode(source)
        val target = File(outDir, "hdr-off.jpg")
        Codec.export(source, decoded, ExportQuality.Optimal, target, "Fructus test", keepHdr = false)
        val bytes = target.readBytes()
        assertNull(decodeWithGainmap(bytes).gainmap)
        assertTrue("no gainmap XMP", "hdrgm" !in String(bytes, Charsets.ISO_8859_1))
    }
}
