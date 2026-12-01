// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.wg.fructus.core.codec.Codec
import de.wg.fructus.core.codec.EncodeSpec
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.codec.ImageTooLargeException
import de.wg.fructus.core.render.BitmapTileSource
import de.wg.fructus.core.render.GlesRenderer
import de.wg.fructus.core.render.PointSliders
import de.wg.fructus.core.render.RenderParams
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T-MEM-1 on the device: a 50 megapixel photo is decoded, previewed, edited and exported without running out of
 * memory, and a photo past the limit is refused with a clear reason. The image is made here (a gradient with
 * some noise-like detail so the JPEG is not tiny); no photo is needed on the phone.
 */
@RunWith(AndroidJUnit4::class)
class LargeImageDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "large-test").apply { mkdirs() }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** 8160 x 6120 = 49.9 MP. Built in horizontal bands so the test itself holds one full bitmap only. */
    private fun fiftyMegapixelJpeg(): File {
        val width = 8160
        val height = 6120
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val row = IntArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val detail = ((x * 7 + y * 13) % 29) * 2
                row[x] = Color.rgb((x * 255 / width + detail).coerceAtMost(255), (y * 255 / height + detail).coerceAtMost(255), 90 + detail)
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1)
        }
        val bytes = try {
            Codec.encode(bitmap, EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Optimal), Codec.iccFor(bitmap, null), null)
        } finally {
            bitmap.recycle()
        }
        return File(dir, "50mp.jpg").apply { writeBytes(bytes) }
    }

    private val exporter get() = Exporter(dir, "Fructus device test") { MemoryInfo.availableBytes(context) }

    private fun export(source: File, params: RenderParams, unchanged: Boolean = false): ExportedFile = runBlocking {
        GlesRenderer(context.assets).use { renderer ->
            exporter.export(source, "50mp.jpg", { params }, ExportOptions(), unchanged = unchanged) { bitmap, p ->
                renderer.render(BitmapTileSource(bitmap), p).output
            }
        }
    }

    @Test
    fun aFiftyMegapixelPhotoPreviewsAndExportsWithThreeSliders() {
        val source = fiftyMegapixelJpeg()
        // Preview: a reduced decode, as the editor does it.
        val preview = Codec.decode(source.readBytes(), maxLongEdge = 2048, availableBytes = MemoryInfo.availableBytes(context))
        assertTrue(preview.bitmap.width <= 2048 && preview.bitmap.height <= 2048)
        preview.bitmap.recycle()

        val params = RenderParams(sliders = PointSliders(exposure = 30, contrast = 20, saturation = 25))
        val exported = export(source, params)
        assertEquals(8160, exported.file.let { android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeFile(it.path, this) }.outWidth })
        // "Optimal" is never larger than the original of the same format.
        assertTrue("${exported.bytes} <= ${source.length()}", exported.bytes <= source.length())
    }

    @Test
    fun anUneditedFiftyMegapixelPhotoComesBackAsTheOriginal() {
        val source = fiftyMegapixelJpeg()
        val exported = export(source, RenderParams(), unchanged = true)
        assertEquals(source.length(), exported.bytes)
        assertTrue(source.readBytes().contentEquals(exported.file.readBytes()))
    }

    @Test
    fun aPhotoPastTheLimitIsRefusedWithTheMessageForIt() {
        // A header that claims 20000 x 20000 pixels; nothing is allocated for it.
        val bomb = File(dir, "bomb.png").apply {
            val size = 20_000
            val crcLess = java.io.ByteArrayOutputStream()
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, crcLess)
            val bytes = crcLess.toByteArray()
            // IHDR width and height sit at bytes 16..23; its CRC (bytes 29..32) covers type and data and must match.
            val buffer = java.nio.ByteBuffer.wrap(bytes).putInt(16, size).putInt(20, size)
            val crc = java.util.zip.CRC32().apply { update(bytes, 12, 17) }
            buffer.putInt(29, crc.value.toInt())
            writeBytes(bytes)
        }
        try {
            Codec.decode(bomb.readBytes())
            fail("expected ImageTooLargeException")
        } catch (e: ImageTooLargeException) {
            assertNotNull(e.message)
            assertEquals(FailureKind.TOO_LARGE, Failures.kindOf(e))
        }
    }

    @Test
    fun notEnoughMemoryIsReportedNotCrashed() {
        val source = fiftyMegapixelJpeg()
        val tight = Exporter(dir, "Fructus device test", availableBytes = { 64L * 1024 * 1024 })
        val failure = try {
            runBlocking { tight.export(source, "50mp.jpg", { RenderParams() }, ExportOptions()) { b, _ -> b } }
            null
        } catch (e: ImageFailure) {
            e
        }
        assertNotNull("a 50 MP decode with 64 MiB free must be refused", failure)
        assertTrue(failure!!.kind == FailureKind.MEMORY || failure.kind == FailureKind.TOO_LARGE)
    }
}
