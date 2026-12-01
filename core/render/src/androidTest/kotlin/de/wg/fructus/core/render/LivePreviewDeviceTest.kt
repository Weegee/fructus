// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The live preview on the phone (T-UI-5): a slider drag costs at most 33 ms per update, and what the cache
 * keeps never changes the picture. UNVERIFIED until this has run on the phone; the numbers go to
 * `adb logcat -s FructusPerf`. Run: `./gradlew :core:render:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=de.wg.fructus.core.render.LivePreviewDeviceTest`.
 */
@RunWith(AndroidJUnit4::class)
class LivePreviewDeviceTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    /** A 12 MP picture with smooth areas, edges and fine detail, scaled to the 2048 px the editor decodes to. */
    private fun preview12Mp(): Bitmap {
        val full = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val row = IntArray(4000)
        for (y in 0 until 3000) {
            for (x in 0 until 4000) {
                val detail = ((x * 7 + y * 13) % 29) - 14
                val band = if ((x / 500 + y / 500) % 2 == 0) 40 else 0
                val r = (x * 255 / 4000 + detail + band).coerceIn(0, 255)
                val g = (y * 255 / 3000 + detail).coerceIn(0, 255)
                val b = (128 + 100 * kotlin.math.sin((x + y) / 300.0)).toInt() + detail
                row[x] = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b.coerceIn(0, 255)
            }
            full.setPixels(row, 0, 4000, 0, y, 4000, 1)
        }
        return Bitmap.createScaledBitmap(full, 2048, 1536, true).also { full.recycle() }
    }

    private fun bytes(bitmap: Bitmap): ByteArray {
        val buffer = java.nio.ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(buffer)
        return buffer.array()
    }

    private fun worstStep(a: Bitmap, b: Bitmap): Int {
        val x = bytes(a)
        val y = bytes(b)
        assertEquals(x.size, y.size)
        return x.indices.maxOf { abs((x[it].toInt() and 0xff) - (y[it].toInt() and 0xff)) }
    }

    private fun median(values: List<Float>) = values.sorted()[values.size / 2]

    @Test
    fun theLivePreviewEqualsThePlainPreviewAfterEveryStepOfADrag() {
        val source = preview12Mp()
        GlesRenderer(assets).use { renderer ->
            val steps = listOf(
                RenderParams(PointSliders(exposure = 20)),
                RenderParams(PointSliders(exposure = 21)),
                RenderParams(PointSliders(exposure = 21, contrast = 30)),
                RenderParams(PointSliders(exposure = 21, contrast = 30, shadows = 40), local = LocalSliders(brilliance = 30)),
                RenderParams(PointSliders(exposure = 25, contrast = 30, shadows = 40), local = LocalSliders(brilliance = 30, definition = 40)),
                RenderParams(PointSliders(exposure = 25, contrast = 30, shadows = 40), local = LocalSliders(brilliance = 30, definition = 40),
                    spatial = SpatialSliders(sharpness = 50, vignette = -30)),
                RenderParams(PointSliders(exposure = 25), geometry = Geometry(1)),
                RenderParams(PointSliders(exposure = 25), geometry = Geometry(1, true)),
                RenderParams(PointSliders(exposure = 25), geometry = Geometry(0, false, PixelRect(300, 200, 1200, 900), -3.0)),
                RenderParams(local = LocalSliders(noise = 40), filter = FilterParams(FilterKeys.ALL.first(), 80)),
                RenderParams(),
            )
            for ((i, params) in steps.withIndex()) {
                val live = renderer.renderLive(source, params)
                val plain = renderer.renderPreview(source, params)
                assertEquals("step $i size", plain.width, live.bitmap.width)
                assertEquals("step $i size", plain.height, live.bitmap.height)
                val worst = worstStep(plain, live.bitmap)
                assertTrue("step $i: live differs from the plain preview by $worst steps", worst <= 1)
            }
        }
    }

    @Test
    fun theExportIsTheSameBeforeAndAfterALivePreview() {
        val source = preview12Mp()
        val params = RenderParams(PointSliders(exposure = 25, contrast = 20))
        GlesRenderer(assets).use { renderer ->
            val before = renderer.render(BitmapTileSource(source), params).output
            renderer.renderLive(source, params)
            renderer.renderLive(source, params.copy(sliders = PointSliders(exposure = 30)))
            renderer.releasePreviewCaches()
            val after = renderer.render(BitmapTileSource(source), params).output
            assertTrue(bytes(before).contentEquals(bytes(after)))
        }
    }

    @Test
    fun aSliderDragStaysUnder33MsMedianOn12Mp() {
        val source = preview12Mp()
        GlesRenderer(assets).use { renderer ->
            for ((name, base) in listOf(
                "exposure" to RenderParams(),
                "exposure with Shadows and Definition" to RenderParams(
                    PointSliders(shadows = 30), local = LocalSliders(brilliance = 20, definition = 30),
                ),
            )) {
                val times = ArrayList<Float>()
                val cached = ArrayList<Int>()
                renderer.renderLive(source, base) // the first frame uploads and compiles; a drag starts from a picture
                for (i in 0 until 60) {
                    val value = (i * 3) % 100 - 50
                    val frame = renderer.renderLive(source, base.copy(sliders = base.sliders.copy(exposure = value)))
                    times += frame.stats.renderMs
                    cached += frame.stats.reused
                }
                val m = median(times)
                Log.i("FructusPerf", "device test drag $name: median=%.1f ms max=%.1f ms passes reused=%d".format(m, times.max(), cached.last()))
                if (name == "exposure") assertTrue("median $m ms for $name", m <= 33f)
            }
        }
    }

    @Test
    fun aSliderLateInTheChainRunsFewerPassesThanOneEarly() {
        val source = preview12Mp()
        GlesRenderer(assets).use { renderer ->
            val base = RenderParams(PointSliders(exposure = 10, contrast = 10), spatial = SpatialSliders(vignette = 10))
            renderer.renderLive(source, base)
            val vignette = renderer.renderLive(source, base.copy(spatial = SpatialSliders(vignette = 20))).stats
            val exposure = renderer.renderLive(source, base.copy(sliders = PointSliders(exposure = 20, contrast = 10))).stats
            assertTrue("vignette drew ${vignette.drawn}, exposure ${exposure.drawn}", vignette.drawn < exposure.drawn)
            assertTrue(vignette.reused > 0)
        }
    }
}
