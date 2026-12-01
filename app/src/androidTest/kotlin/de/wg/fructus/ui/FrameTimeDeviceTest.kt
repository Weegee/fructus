// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.Choreographer
import android.view.FrameMetrics
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.GlesRenderer
import de.wg.fructus.toRenderParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

/**
 * Frame times of the editor while a slider is dragged and while the picture is turned and mirrored, on the
 * display's own rate (120 Hz on the Pixel 8 Pro), once with the bitmap path and once with the zero-copy surface
 * path, so the two can be compared. It hosts the real [EditorScreen] with the real renderer and
 * the same loop as the view model (latest edit wins, render on its own thread) and takes the time the app needs
 * per frame from FrameMetrics. Pass marks: p90 at most 8.3 ms and at most 1 % of the frames over that.
 * UNVERIFIED until it has run on the phone; the numbers go to `adb logcat -s FructusPerf`.
 * The phone must be unlocked and stay awake (`adb shell svc power stayon usb`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class FrameTimeDeviceTest {
    private class Phase(val name: String, val seconds: Int) {
        val durations = ArrayList<Long>()
        var frames = 0
    }

    private fun picture(): Bitmap {
        val w = 2048
        val h = 1536
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val detail = ((x * 7 + y * 13) % 29) - 14
                val r = (x * 255 / w + detail).coerceIn(0, 255)
                val g = (y * 255 / h + detail).coerceIn(0, 255)
                val b = (128 + 100 * sin((x + y) / 200.0)).toInt().coerceIn(0, 255)
                row[x] = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
        return bitmap
    }

    @Test
    fun sliderDragAndTurnsRunAtTheDisplayRateOnTheBitmapPath() = run(useSurface = false)

    @Test
    fun sliderDragAndTurnsRunAtTheDisplayRateOnTheSurfacePath() = run(useSurface = true)

    private fun run(useSurface: Boolean) {
        val path = if (useSurface) "surface" else "bitmap"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = picture()
        val controller = EditorController()
        val original = source.asImageBitmap()
        var preview by mutableStateOf<ImageBitmap?>(null)
        var surfaceFrame by mutableStateOf<IntSize?>(null)
        var orientation by mutableStateOf<Orientation?>(null)
        val glThread = Executors.newSingleThreadExecutor { Thread(it, "FrameTimeRender") }
        val gl = glThread.asCoroutineDispatcher()
        var renderer: GlesRenderer? = null
        val scope = CoroutineScope(Dispatchers.Main)
        val host = object : PreviewSurfaceHost {
            override val wanted get() = useSurface
            override val frameSize get() = surfaceFrame
            override fun attach(surface: Surface) {
                glThread.execute { runCatching { (renderer ?: GlesRenderer(context.assets).also { renderer = it }).attachDisplay(surface) }
                    .onFailure { Log.w("FructusPerf", "device test: surface path failed: ${it.message}") } }
            }

            override fun detach() {
                glThread.submit { renderer?.detachDisplay() }.get(2, TimeUnit.SECONDS)
                surfaceFrame = null
            }
        }
        val phases = listOf(Phase("slider drag", 5), Phase("turn and mirror", 6))
        val done = CountDownLatch(1)
        var refreshRate = 0f

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    FructusTheme(dark = false) {
                        EditorScreen(controller, original, preview, onClose = {}, onDone = {}, previewOrientation = orientation, previewSurface = host)
                    }
                }
                refreshRate = activity.display?.refreshRate ?: 0f
                scope.launch {
                    snapshotFlow { controller.live to (controller.area == Area.CROP) }
                        .map { (state, cropping) -> state.toRenderParams(ImageSize(source.width, source.height), angleAndCrop = !cropping) }
                        .distinctUntilChanged()
                        .conflate()
                        .collect { params ->
                            val drawn = withContext(gl) {
                                val r = renderer ?: GlesRenderer(context.assets).also { renderer = it }
                                val onSurface = if (useSurface && r.hasDisplay) r.renderLiveSurface(source, params) else null
                                if (onSurface != null) IntSize(onSurface.width, onSurface.height) to null
                                else null to r.renderLive(source, params).bitmap
                            }
                            if (drawn.first != null) surfaceFrame = drawn.first
                            else {
                                surfaceFrame = null
                                orientation = Orientation(params.geometry.quarterTurns, params.geometry.mirror, params.geometry.crop != null)
                                preview = drawn.second!!.asImageBitmap()
                            }
                        }
                }
                val handler = Handler(Looper.getMainLooper())
                var current = 0
                var phaseStart = 0L
                var turned = 0L
                var steps = 0
                activity.window.addOnFrameMetricsAvailableListener({ _, metrics, _ ->
                    val p = phases.getOrNull(current) ?: return@addOnFrameMetricsAvailableListener
                    p.frames++
                    if (p.frames > WARMUP_FRAMES) p.durations += metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                }, handler)
                controller.selectArea(Area.ADJUST)
                Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                    override fun doFrame(frameTimeNanos: Long) {
                        if (phaseStart == 0L) phaseStart = frameTimeNanos
                        val t = (frameTimeNanos - phaseStart) / 1e9
                        if (t >= phases[current].seconds) {
                            current++
                            phaseStart = frameTimeNanos
                            if (current >= phases.size) {
                                done.countDown()
                                return
                            }
                            controller.selectArea(Area.CROP)
                        } else if (current == 0) {
                            // A finger moving the slider: one new value every frame, up and down.
                            controller.select(Adjustment.EXPOSURE)
                            controller.slide(Adjustment.EXPOSURE, (50 * sin(t * 2 * PI * 0.5)).toInt())
                        } else if (frameTimeNanos - turned > 450_000_000L) {
                            turned = frameTimeNanos
                            if (steps++ % 3 == 2) controller.mirror() else controller.rotateLeft()
                        }
                        Choreographer.getInstance().postFrameCallback(this)
                    }
                })
            }
            assertTrue("the run did not finish", done.await(60, TimeUnit.SECONDS))
        }
        scope.cancel()
        glThread.execute { renderer?.close() }
        glThread.shutdown()

        val budget = 8_300_000L
        val failures = ArrayList<String>()
        for (p in phases) {
            val sorted = p.durations.sorted()
            if (sorted.isEmpty()) {
                failures += "${p.name}: no frames"
                continue
            }
            val p50 = sorted[sorted.size / 2] / 1e6
            val p90 = sorted[sorted.size * 9 / 10] / 1e6
            val p99 = sorted[(sorted.size * 99 / 100).coerceAtMost(sorted.size - 1)] / 1e6
            val janky = sorted.count { it > budget } * 100.0 / sorted.size
            val fps = p.frames / p.seconds.toDouble()
            Log.i("FructusPerf", "device test $path path, ${p.name}: display=%.0f Hz frames/s=%.0f p50=%.1f p90=%.1f p99=%.1f ms janky=%.1f %%"
                .format(refreshRate, fps, p50, p90, p99, janky))
            if (p90 > budget / 1e6) failures += "${p.name}: p90 %.1f ms over 8.3 ms".format(p90)
            if (janky > 1.0) failures += "${p.name}: %.1f %% of the frames over 8.3 ms".format(janky)
            if (fps < 100) failures += "${p.name}: only %.0f frames per second".format(fps)
        }
        if (refreshRate < 119f) failures += "the display runs at $refreshRate Hz, not 120"
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    private companion object {
        /** The first frames of a phase carry the shader compile and the first uploads. */
        const val WARMUP_FRAMES = 15
    }
}
