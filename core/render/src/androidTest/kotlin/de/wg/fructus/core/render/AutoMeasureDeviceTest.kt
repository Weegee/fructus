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
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The measure image of Auto on the phone: it is the block mean of the linear source at the analysis size, Exposure
 * acts on it, and a measuring session gives the same images as single measures. The timing tests only log to
 * `adb logcat -s FructusAuto`: this debug build runs in a background process and is far slower than the app, so the
 * budget of a tap (150 ms on voyager) is checked in the app (`auto measure=` in `adb logcat -s FructusPerf`). Run: `./gradlew :core:render:connectedDebugAndroidTest
 * -Pandroid.testInstrumentationRunnerArguments.class=de.wg.fructus.core.render.AutoMeasureDeviceTest`.
 */
@RunWith(AndroidJUnit4::class)
class AutoMeasureDeviceTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    /**
     * A grey ramp across, a colour ramp down and four flat patches, as the bench test of the measure image. Opaque
     * like a decoded JPEG: a bitmap with alpha would be unpremultiplied on every upload, which the app never does.
     */
    private fun synthetic(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setHasAlpha(false)
        val row = IntArray(width)
        val patches = listOf(Triple(200, 40, 30), Triple(30, 160, 60), Triple(40, 60, 210), Triple(240, 230, 200))
        for (y in 0 until height) {
            for (x in 0 until width) {
                val fx = x / (width - 1f)
                val fy = y / (height - 1f)
                var r = (fx * 255).roundToInt()
                var g = ((0.5f * fx + 0.5f * fy) * 255).roundToInt()
                var b = (fy * 255).roundToInt()
                val i = (x - 100) / 260
                if (y in 100 until 300 && x >= 100 && i < 4 && x - 100 - 260 * i < 200) {
                    r = patches[i].first; g = patches[i].second; b = patches[i].third
                }
                row[x] = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1)
        }
        return bitmap
    }

    private fun linear(code: Int): Double {
        val c = code / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /** The block mean of the linear source as an_accum.frag forms it, channel [c] of texel ([ax], [ay]). */
    private fun blockMean(bitmap: Bitmap, aw: Int, ah: Int, ax: Int, ay: Int, c: Int): Double {
        val x0 = ax * bitmap.width / aw
        val x1 = (ax + 1) * bitmap.width / aw
        val y0 = ay * bitmap.height / ah
        val y1 = (ay + 1) * bitmap.height / ah
        var sum = 0.0
        for (y in y0 until y1) for (x in x0 until x1) sum += linear((bitmap.getPixel(x, y) shr (16 - 8 * c)) and 0xff)
        return sum / ((x1 - x0) * (y1 - y0))
    }

    @Test
    fun withoutSlidersItIsTheBlockMeanOfTheLinearSource() {
        val source = synthetic(1200, 900)
        GlesRenderer(assets).use { renderer ->
            val m = renderer.measure(source, RenderParams())
            assertEquals(512, m.width)
            assertEquals(384, m.height)
            var worst = 0.0
            for (ay in 0 until m.height step 7) for (ax in 0 until m.width step 5) for (c in 0..2) {
                worst = maxOf(worst, abs(m.rgba[(ay * m.width + ax) * 4 + c] - blockMean(source, m.width, m.height, ax, ay, c)))
            }
            assertTrue("largest difference $worst", worst <= 2e-3)
        }
    }

    @Test
    fun exposurePlus50DoublesTheLight() {
        val source = synthetic(1200, 900)
        GlesRenderer(assets).use { renderer ->
            val plain = renderer.measure(source, RenderParams())
            val brighter = renderer.measure(source, RenderParams(PointSliders(exposure = 50)))
            var checked = 0
            for (p in 0 until plain.width * plain.height) {
                // Only pixels far from the clip: a channel at 1 moves the others through the clip to the gamut.
                if ((0..2).any { plain.rgba[p * 4 + it] >= 0.24f }) continue
                for (c in 0..2) {
                    assertEquals(2 * plain.rgba[p * 4 + c], brighter.rgba[p * 4 + c], 2e-3f)
                }
                checked++
            }
            assertTrue("pixels checked $checked", checked > 20000)
        }
    }

    /** A measuring session keeps the uploaded chunks; its images are the ones single measures give. */
    @Test
    fun aMeasuringSessionGivesTheSameImages() {
        val source = synthetic(2500, 1800)
        GlesRenderer(assets).use { renderer ->
            val plain = renderer.measure(source, RenderParams())
            val brighter = renderer.measure(source, RenderParams(PointSliders(exposure = 50)))
            val (a, b, c) = renderer.measuring(source) { measure ->
                Triple(measure(RenderParams()), measure(RenderParams(PointSliders(exposure = 50))), measure(RenderParams()))
            }
            assertTrue(plain.rgba.contentEquals(a.rgba))
            assertTrue(brighter.rgba.contentEquals(b.rgba))
            assertTrue(plain.rgba.contentEquals(c.rgba))
        }
    }

    /**
     * What a session does to be quick changes no value: one upload of the whole photo, the kept linear chunks, the
     * left-out Exposure pass that would change nothing, the kept sum and the hint (right, wrong or missing) give
     * the images of the plain way bit for bit. The sets differ in the sliders of the chunk passes and in those
     * after them.
     */
    private fun quickAndPlainAgree(width: Int, height: Int, sets: List<Map<String, Int>>) {
        val source = synthetic(width, height)
        GlesRenderer(assets).use { renderer ->
            renderer.measureShortcuts = false
            val plain = renderer.measuring(source) { measure -> sets.map { measure(params(it)).rgba } }
            renderer.measureShortcuts = true
            val quick = renderer.measuring(source) { measure ->
                sets.mapIndexed { i, set ->
                    if (i % 3 == 1) measure.prepare(params(set))
                    if (i % 3 == 2) measure.prepare(params(mapOf("exposure" to 5, "tint" to 3)))
                    measure(params(set)).rgba
                }
            }
            for (i in sets.indices) assertTrue("set $i of $width x $height: ${sets[i]}", plain[i].contentEquals(quick[i]))
        }
    }

    @Test
    fun theShortcutsOfASessionChangeNoImage() {
        quickAndPlainAgree(
            2500, 1800,
            listOf(
                emptyMap(),
                mapOf("exposure" to 37),
                mapOf("exposure" to 37, "vibrance" to 20, "saturation" to -15, "brilliance" to 30),
                mapOf("exposure" to 37, "brightness" to 12),
                mapOf("black_point" to 12),
                mapOf("warmth" to 40, "tint" to -25),
                mapOf("exposure" to -20, "black_point" to 8, "tint" to 10, "brightness" to 15, "brilliance" to -20),
                mapOf("brilliance" to 45),
                emptyMap(),
            ),
        )
    }

    /** A photo too large for the kept linear chunks still comes from one upload. */
    @Test
    fun theShortcutsChangeNoImageOfALargePhoto() {
        quickAndPlainAgree(4800, 3600, listOf(emptyMap(), mapOf("exposure" to 24, "tint" to 9), mapOf("exposure" to 24, "tint" to 9, "vibrance" to 30)))
    }

    @Test
    fun measuringA12MpPhotoIsTimed() {
        val source = synthetic(4000, 3000)
        GlesRenderer(assets).use { renderer ->
            renderer.measure(source, RenderParams())
            val times = (1..5).map {
                val start = System.nanoTime()
                renderer.measure(source, RenderParams())
                (System.nanoTime() - start) / 1e6
            }
            val median = times.sorted()[times.size / 2]
            Log.i("FructusAuto", "measure 4000 x 3000: median %.1f ms, runs %s".format(median, times.joinToString { "%.1f".format(it) }))
        }
    }

    /** The render parameters for the slider values Auto asks for (only the sliders of auto.json occur). */
    private fun params(v: Map<String, Int>) = RenderParams(
        sliders = PointSliders(
            exposure = v["exposure"] ?: 0, blackPoint = v["black_point"] ?: 0, brightness = v["brightness"] ?: 0,
            contrast = v["contrast"] ?: 0, highlights = v["highlights"] ?: 0, shadows = v["shadows"] ?: 0,
            saturation = v["saturation"] ?: 0, vibrance = v["vibrance"] ?: 0, warmth = v["warmth"] ?: 0, tint = v["tint"] ?: 0,
        ),
        local = LocalSliders(brilliance = v["brilliance"] ?: 0),
    )

    /** One Auto as the app runs it (EditorViewModel.auto): every measure and the computation, on a 12 MP photo. */
    @Test
    fun autoOnA12MpPhotoIsTimed() {
        val source = synthetic(4000, 3000)
        fun read(name: String) = assets.open("shader/$name").bufferedReader().use { it.readText() }
        val rules = AutoAdjust(read("auto.json"), read("sliders.json"))
        val input = AutoInput(emptyMap(), Primaries.of(source.colorSpace), 0.0, gainMap = false)
        GlesRenderer(assets).use { renderer ->
            renderer.measure(source, RenderParams())
            val runs = (1..5).map {
                var measureNs = 0L
                var calls = 0
                val start = System.nanoTime()
                renderer.measuring(source) { measure ->
                    rules.compute(
                        input,
                        prepare = { requested ->
                            val t = System.nanoTime()
                            measure.prepare(params(requested))
                            measureNs += System.nanoTime() - t
                        },
                        measure = { requested ->
                            val t = System.nanoTime()
                            measure(params(requested)).also { measureNs += System.nanoTime() - t; calls++ }
                        },
                    )
                }
                Triple((System.nanoTime() - start) / 1e6, measureNs / 1e6, calls)
            }
            val median = runs.sortedBy { it.first }[runs.size / 2]
            Log.i(
                "FructusAuto",
                "auto 4000 x 3000: median %.1f ms (measure %.1f ms in %d calls, compute %.1f ms), runs %s".format(
                    median.first, median.second, median.third, median.first - median.second, runs.joinToString { "%.1f".format(it.first) },
                ),
            )
        }
    }
}
