// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.wg.fructus.core.codec.Codec
import de.wg.fructus.core.codec.EncodeSpec
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.render.BitmapTileSource
import de.wg.fructus.core.render.Geometry
import de.wg.fructus.core.render.GlesRenderer
import de.wg.fructus.core.render.PixelRect
import de.wg.fructus.core.render.RenderParams
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T-COL-1 on the device: a Display P3 JPEG leaves the exporter with the same stored values and
 * the same profile. The bug this guards against read P3 pixels as sRGB ints and tagged them P3
 * again, which made camera photos about a quarter more saturated.
 */
@RunWith(AndroidJUnit4::class)
class ColourFidelityDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "colour-test").apply { mkdirs() }
    private val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    /** Four 320 x 240 quadrants in P3 colours that sRGB cannot hold exactly, plus a grey and a mid-saturated one. */
    private fun p3Jpeg(): File {
        val colours = listOf(Color.rgb(235, 60, 70), Color.rgb(60, 190, 90), Color.rgb(70, 90, 215), Color.rgb(128, 128, 128))
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888, false, p3)
        val pixels = IntArray(640 * 480) { colours[(it % 640) / 320 + 2 * (it / 640 / 240)] }
        bitmap.setPixels(pixels, 0, 640, 0, 0, 640, 480)
        val bytes = Codec.encode(bitmap, EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Optimal), Codec.iccFor(bitmap, null), null)
        return File(dir, "p3.jpg").apply { writeBytes(bytes) }
    }

    private fun export(source: File, params: RenderParams): File = runBlocking {
        GlesRenderer(context.assets).use { renderer ->
            Exporter(dir, "Fructus device test").export(source, "p3.jpg", params, ExportOptions()) { bitmap, p ->
                renderer.render(BitmapTileSource(bitmap), p).output
            }.file
        }
    }

    private fun decode(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }

    /** Mean stored (not converted) RGB of a rectangle. */
    private fun mean(bitmap: Bitmap, left: Int, top: Int, width: Int, height: Int): IntArray {
        check(bitmap.config == Bitmap.Config.ARGB_8888)
        val buffer = ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(buffer)
        val bytes = buffer.array()
        val sum = LongArray(3)
        for (y in top until top + height) for (x in left until left + width) {
            for (c in 0..2) sum[c] += (bytes[(y * bitmap.width + x) * 4 + c].toInt() and 0xff).toLong()
        }
        return IntArray(3) { (sum[it] / (width * height)).toInt() }
    }

    private fun assertClose(expected: IntArray, actual: IntArray, what: String) {
        val worst = (0..2).maxOf { abs(expected[it] - actual[it]) }
        // JPEG twice costs a few steps; reading P3 as sRGB costs 20 and more on these patches.
        assertTrue("$what: expected ${expected.toList()}, got ${actual.toList()}", worst <= 6)
    }

    @Test
    fun unchangedExportKeepsStoredValuesAndProfile() {
        val source = p3Jpeg()
        val before = decode(source)
        val after = decode(export(source, RenderParams()))
        assertEquals(p3, after.colorSpace)
        for ((i, p) in listOf(80 to 60, 400 to 60, 80 to 300, 400 to 300).withIndex()) {
            assertClose(mean(before, p.first, p.second, 120, 120), mean(after, p.first, p.second, 120, 120), "patch $i")
        }
    }

    @Test
    fun straightenedCropKeepsStoredValuesAndProfile() {
        val source = p3Jpeg()
        val before = decode(source)
        // Inside the top left quadrant, and so is everything the 3 degrees turn brings in.
        val crop = Geometry(crop = PixelRect(60, 45, 200, 150), angle = 3.0)
        val after = decode(export(source, RenderParams(geometry = crop)))
        assertEquals(p3, after.colorSpace)
        assertEquals(200, after.width)
        assertClose(mean(before, 100, 80, 120, 80), mean(after, 40, 35, 120, 80), "cropped patch")
    }
}
