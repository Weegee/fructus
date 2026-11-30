// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** T-RES-1 and tiled export on the device. */
@RunWith(AndroidJUnit4::class)
class ExportDeviceTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    @Test
    fun exportKeepsThePixelSizeOf12And50Mp() {
        GlesRenderer(assets).use { renderer ->
            for ((w, h) in listOf(4000 to 3000, 8160 to 6120)) {
                val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(120, 140, 160)) }
                val plain = renderer.render(BitmapTileSource(source), RenderParams(exposureEv = 0.5f)).output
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
            val preview = renderer.renderPreview(source, RenderParams(exposureEv = 0.5f))
            assertTrue(preview.isPremultiplied)
            Canvas(Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)).drawBitmap(preview, 0f, 0f, null)
            val export = renderer.render(BitmapTileSource(source), RenderParams(exposureEv = 0.5f)).output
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
            val params = RenderParams(exposureEv = 0.3f, contrast = 1.2f, geometry = Geometry(3, true, PixelRect(4, 6, 50, 80)))
            val whole = renderer.render(BitmapTileSource(source), params, tile = 4096).output
            val tiled = renderer.render(BitmapTileSource(source), params, tile = 16).output
            assertTrue(whole.sameAs(tiled))
        }
    }
}
