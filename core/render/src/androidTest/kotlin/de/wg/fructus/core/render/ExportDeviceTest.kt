// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** T-RES-1 and tiled export on the device. */
@RunWith(AndroidJUnit4::class)
class ExportDeviceTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    @Test
    fun exportKeepsThePixelSizeOf12And50Mp() {
        GlesRenderer(assets).use { renderer ->
            for ((w, h) in listOf(4000 to 3000, 8160 to 6120)) {
                val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120, 140, 160)) }
                val plain = renderer.render(BitmapTileSource(source), RenderParams(PointSliders(exposure = 25))).output
                assertEquals(w, plain.width)
                assertEquals(h, plain.height)
                plain.recycle()
                val turned = renderer.render(BitmapTileSource(source), RenderParams(geometry = Geometry(1))).output
                assertEquals(h, turned.width)
                assertEquals(w, turned.height)
                turned.recycle()
                source.recycle()
            }
        }
    }

    @Test
    fun previewCanBeDrawnOnACanvas() {
        // A Canvas throws for unpremultiplied bitmaps with alpha; the editor draws the preview.
        val source = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128, 200, 100, 50)) }
        GlesRenderer(assets).use { renderer ->
            val preview = renderer.renderPreview(source, RenderParams(PointSliders(exposure = 25)))
            assertTrue(preview.isPremultiplied)
            Canvas(Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)).drawBitmap(preview, 0f, 0f, null)
            val export = renderer.render(BitmapTileSource(source), RenderParams(PointSliders(exposure = 25))).output
            // Same colour; premultiplying at alpha 128 and back may move a channel by one step.
            val e = export.getPixel(10, 10)
            val p = preview.getPixel(10, 10)
            assertEquals(Color.alpha(e), Color.alpha(p))
            for (channel in listOf(Color::red, Color::green, Color::blue)) {
                assertTrue(kotlin.math.abs(channel(e) - channel(p)) <= 1)
            }
        }
    }

    @Test
    fun tiledExportEqualsASinglePass() {
        val source = Bitmap.createBitmap(97, 61, Bitmap.Config.ARGB_8888)
        for (y in 0 until 61) for (x in 0 until 97) source.setPixel(x, y, Color.argb(255, x * 2, y * 4, (x + y) % 256))
        GlesRenderer(assets).use { renderer ->
            val params = RenderParams(PointSliders(exposure = 15, contrast = 40), geometry = Geometry(3, true, PixelRect(4, 6, 50, 80)))
            val whole = renderer.render(BitmapTileSource(source), params, tile = 4096).output
            val tiled = renderer.render(BitmapTileSource(source), params, tile = 16).output
            assertTrue(whole.sameAs(tiled))
        }
    }

    @Test
    fun cropAndAngleGiveExactlyTheCropSizeAt12And50Mp() { // T-RES-1
        val flat = Color.rgb(120, 140, 160)
        GlesRenderer(assets).use { renderer ->
            for ((w, h) in listOf(4000 to 3000, 8160 to 6120)) {
                val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(flat) }
                val geometries = listOf(
                    Geometry(0, false, PixelRect(100, 50, 2999, 2001)),
                    Geometry(1, true, PixelRect(7, 9, 2001, 2777)),
                    Geometry(3, false, PixelRect(40, 30, 2400, 2999), -4.2), // several tiles, turned
                    Geometry(0, false, PixelRect(-1, 0, w + 1, h), 1.5), // pokes out by a pixel: edge clamped
                )
                for (g in geometries) {
                    val out = renderer.render(BitmapTileSource(source), RenderParams(geometry = g)).output
                    val expected = g.outputSize(PixelSize(w, h))
                    assertEquals("$g", expected, PixelSize(out.width, out.height))
                    // a flat picture stays flat, also in the corners of a straightened export
                    for ((x, y) in listOf(0 to 0, out.width - 1 to 0, 0 to out.height - 1, out.width / 2 to out.height / 2, out.width - 1 to out.height - 1)) {
                        val c = out.getPixel(x, y)
                        assertTrue("$g at $x,$y", abs(Color.red(c) - 120) <= 1 && abs(Color.green(c) - 140) <= 1 && abs(Color.blue(c) - 160) <= 1)
                    }
                    out.recycle()
                }
                source.recycle()
            }
        }
    }

    @Test
    fun aPositiveAngleTurnsTheExportClockwise() {
        // Left half red, right half blue: a vertical line. Clockwise, its top end moves right.
        val source = Bitmap.createBitmap(200, 150, Bitmap.Config.ARGB_8888)
        for (y in 0 until 150) for (x in 0 until 200) source.setPixel(x, y, if (x < 100) Color.RED else Color.BLUE)
        GlesRenderer(assets).use { renderer ->
            val out = renderer.render(BitmapTileSource(source), RenderParams(geometry = Geometry(angle = 10.0))).output
            fun boundary(y: Int): Int = (0 until out.width).first { Color.blue(out.getPixel(it, y)) > 128 }
            assertTrue("top ${boundary(20)} bottom ${boundary(130)}", boundary(20) > boundary(130) + 15)
            // 110 rows at 10 degrees move the line by about 19 pixels
            assertEquals(110 * Math.tan(Math.toRadians(10.0)), (boundary(20) - boundary(130)).toDouble(), 2.0)
        }
    }

    @Test
    fun straightenedTiledExportEqualsASinglePass() {
        val source = Bitmap.createBitmap(97, 61, Bitmap.Config.ARGB_8888)
        for (y in 0 until 61) for (x in 0 until 97) source.setPixel(x, y, Color.argb(255, x * 2, y * 4, (x + y) % 256))
        GlesRenderer(assets).use { renderer ->
            val params = RenderParams(PointSliders(exposure = 15, contrast = 40), geometry = Geometry(3, true, PixelRect(4, 6, 50, 80), -6.5))
            val whole = renderer.render(BitmapTileSource(source), params, tile = 4096).output
            val tiled = renderer.render(BitmapTileSource(source), params, tile = 16).output
            assertTrue(whole.sameAs(tiled))
        }
    }

    @Test
    fun previewKeepsCropAndAngleInProportion() {
        val source = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(90, 90, 90)) }
        GlesRenderer(assets).use { renderer ->
            val geometry = Geometry(0, false, PixelRect(400, 300, 2000, 1500), 3.0)
            val preview = renderer.renderPreview(source, RenderParams(geometry = geometry))
            // 2048 / 4000 = 0.512
            assertEquals(PixelSize(1024, 768), PixelSize(preview.width, preview.height))
            assertTrue(preview.isPremultiplied)
            val turned = renderer.renderPreview(source, RenderParams(geometry = Geometry(1, false, PixelRect(300, 400, 1500, 2000), -3.0)))
            assertEquals(PixelSize(768, 1024), PixelSize(turned.width, turned.height))
        }
    }

    /** The stored RGBA bytes of an ARGB_8888 bitmap, not converted to any colour space. */
    private fun stored(bitmap: Bitmap): ByteArray {
        val buffer = java.nio.ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(buffer)
        return buffer.array()
    }

    private fun worstStep(a: ByteArray, b: ByteArray): Int = a.indices.maxOf { kotlin.math.abs((a[it].toInt() and 0xff) - (b[it].toInt() and 0xff)) }

    @Test
    fun displayP3SourceKeepsItsStoredValues() {
        // T-COL-1: the shaders keep the encoding, so what goes in comes out, whatever the colour space.
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val source = Bitmap.createBitmap(97, 61, Bitmap.Config.ARGB_8888, false, p3)
        for (y in 0 until 61) for (x in 0 until 97) source.setPixel(x, y, Color.argb(255, x * 2, y * 4, (x + y) % 256))
        GlesRenderer(assets).use { renderer ->
            val out = renderer.render(BitmapTileSource(source), RenderParams()).output
            assertTrue("deviation ${worstStep(stored(source), stored(out))}", worstStep(stored(source), stored(out)) <= 1)
            val preview = renderer.renderPreview(source, RenderParams())
            assertEquals(p3, preview.colorSpace)
        }
    }

    @Test
    fun otherConfigsAndPremultipliedAlphaReadTheSameValues() {
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val plain = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888, true, p3)
        for (y in 0 until 24) for (x in 0 until 32) plain.setPixel(x, y, Color.argb(255, 40 + x * 5, 200 - y * 6, 90))
        val half = plain.copy(Bitmap.Config.RGBA_F16, false)
        val region = PixelRect(5, 4, 20, 10)
        val expected = BitmapTileSource(plain).readRgba8(region)
        val fromF16 = BitmapTileSource(half).readRgba8(region)
        for (i in 0 until 20 * 10 * 4) {
            assertTrue("F16 byte $i", kotlin.math.abs((expected.get(i).toInt() and 0xff) - (fromF16.get(i).toInt() and 0xff)) <= 1)
        }
        // Premultiplied alpha comes back unpremultiplied, as Bitmap.getPixels gave it.
        val translucent = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888, true).apply { eraseColor(Color.argb(128, 200, 100, 50)) }
        assertTrue(translucent.isPremultiplied)
        val rgba = BitmapTileSource(translucent).readRgba8(PixelRect(0, 0, 8, 8))
        val wanted = intArrayOf(200, 100, 50, 128)
        for (c in 0..3) assertTrue("channel $c: ${rgba.get(c).toInt() and 0xff}", kotlin.math.abs((rgba.get(c).toInt() and 0xff) - wanted[c]) <= 2)
        // Unpremultiplied alpha in Display P3 is read as stored, region by region.
        val loose = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888, true, p3).apply { isPremultiplied = false }
        for (y in 0 until 12) for (x in 0 until 16) loose.setPixel(x, y, Color.argb(100 + x, 30 + x * 9, 200 - y * 9, 60))
        val all = stored(loose)
        val part = BitmapTileSource(loose).readRgba8(PixelRect(3, 2, 8, 6))
        for (row in 0 until 6) for (col in 0 until 32) {
            assertEquals("row $row byte $col", all[((2 + row) * 16 + 3) * 4 + col], part.get(row * 32 + col))
        }
    }
}
