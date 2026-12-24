// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The live preview on the phone (T-UI-5): what the cache keeps never changes the picture, and the time of a slider
 * drag goes to `adb logcat -s FructusPerf`. This is the debug build, whose CPU side about triples the time of a
 * render; whether the editor keeps the display rate is measured on the release-like build by `make test-frames`. Run: `./gradlew :core:render:connectedDebugAndroidTest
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

    /** Noise Reduction and Athletic run over 20 passes each: a slider after them must not draw them on every step. */
    @Test
    fun aLongStageBeforeTheSliderIsNotDrawnOnEveryStep() {
        val source = preview12Mp()
        val noise = LocalSliders(noise = 40)
        val athletic = FilterParams("athletic", 80)
        GlesRenderer(assets).use { renderer ->
            for ((name, base) in listOf(
                "noise" to RenderParams(local = noise),
                "athletic" to RenderParams(filter = athletic),
                "both" to RenderParams(local = noise, filter = athletic),
            )) {
                fun step(vignette: Int, draft: Boolean) =
                    renderer.renderLive(source, base.copy(spatial = SpatialSliders(vignette = vignette)), draft = draft)
                step(10, draft = false)
                step(11, draft = true)
                val drag = step(12, draft = true)
                assertEquals("$name: a step of the vignette draws the vignette and the output", 2, drag.stats.drawn)
                val exact = step(12, draft = false)
                val worst = worstStep(renderer.renderPreview(source, base.copy(spatial = SpatialSliders(vignette = 12))), exact.bitmap)
                assertTrue("$name: live differs from the plain preview by $worst steps", worst <= 1)
            }
        }
    }

    @Test
    fun aSliderDragOn12MpIsTimed() {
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
                assertTrue("no render was timed for $name", times.size == 60 && m > 0f)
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

    @Test
    fun aStepOfAPointSliderUploadsNoSourcePixelsAgainWhileShadowsAreSet() {
        val source = preview12Mp()
        fun params(exposure: Int) = RenderParams(PointSliders(exposure = exposure, shadows = 40), local = LocalSliders(brilliance = 30, definition = 20))
        GlesRenderer(assets).use { renderer ->
            renderer.renderLive(source, params(10))
            assertTrue("the first frame uploads the source", renderer.sourceUploads > 0)
            for (exposure in 11..15) {
                // Counted anew for every step: the plain preview below uploads its own pixels.
                val uploaded = renderer.sourceUploads
                val live = renderer.renderLive(source, params(exposure))
                assertEquals("exposure $exposure uploaded source pixels again", uploaded, renderer.sourceUploads)
                // The kept chunks must not change the picture: the plain preview uploads its own.
                val worst = worstStep(renderer.renderPreview(source, params(exposure)), live.bitmap)
                assertTrue("exposure $exposure: live differs from the plain preview by $worst steps", worst <= 1)
            }
        }
    }

    @Test
    fun aDraftStepKeepsTheGuidesAndTheRenderAfterTheDragIsExact() {
        val source = preview12Mp()
        fun params(exposure: Int) = RenderParams(PointSliders(exposure = exposure, shadows = 40), local = LocalSliders(brilliance = 30, definition = 20))
        GlesRenderer(assets).use { renderer ->
            val exact = renderer.renderLive(source, params(10)).stats.drawn
            // Once more, as the first render of all compiles and uploads for longer than the guides may age.
            renderer.renderLive(source, params(10))
            // The drag: a step draws the chain with the guides it has, far fewer passes than the analysis and the chain.
            val draft = renderer.renderLive(source, params(15), draft = true).stats.drawn
            assertTrue("a draft step drew $draft passes, an exact one $exact", draft < exact / 2)
            // The release: the same edit rendered exactly equals the plain preview, whatever the draft left in the cache.
            val after = renderer.renderLive(source, params(15))
            val worst = worstStep(renderer.renderPreview(source, params(15)), after.bitmap)
            assertTrue("after the drag the live preview differs from the plain one by $worst steps", worst <= 1)
            // Guides that are too old are made anew even in a draft.
            Thread.sleep(GUIDE_REFRESH_MS + 30)
            val late = renderer.renderLive(source, params(16), draft = true).stats.drawn
            assertTrue("a draft after ${GUIDE_REFRESH_MS + 30} ms drew $late passes, an exact one $exact", late > exact / 2)
        }
    }

    @Test
    fun aFailedRenderLeavesNoTextureBehind() {
        val source = preview12Mp()
        val params = RenderParams(PointSliders(exposure = 10, shadows = 40), local = LocalSliders(definition = 20))
        GlesRenderer(assets).use { renderer ->
            // "an:" fails inside the analysis (a chunk in flight), "t:" inside the tile chain.
            for (prefix in listOf("an:", "t:")) {
                renderer.trace = { name, _, _, _ -> if (name.startsWith(prefix)) throw IllegalStateException("trace failed at $name") }
                for (live in listOf(false, true)) {
                    try {
                        if (live) renderer.renderLive(source, params) else renderer.render(BitmapTileSource(source), params)
                        org.junit.Assert.fail("expected the trace to fail the render")
                    } catch (e: IllegalStateException) {
                        assertTrue(e.message, e.message!!.startsWith("trace failed"))
                    }
                    assertEquals("textures left after a failed ${if (live) "live" else "export"} render at $prefix", 0, renderer.textureCount)
                }
            }
            // And the renderer works afterwards.
            renderer.trace = null
            assertEquals(2048, renderer.renderLive(source, params).bitmap.width)
        }
    }

    // The zero-copy path: the picture goes to a window surface (here the surface of an ImageReader, which hands the
    // pixels back for the check) and never through glReadPixels or a bitmap.

    private fun readerBytes(reader: ImageReader): ByteArray {
        val deadline = System.nanoTime() + 2_000_000_000L
        var image = reader.acquireLatestImage()
        while (image == null && System.nanoTime() < deadline) {
            Thread.sleep(5)
            image = reader.acquireLatestImage()
        }
        checkNotNull(image) { "the surface got no frame" }
        image.use {
            val plane = it.planes[0]
            val out = ByteArray(it.width * it.height * 4)
            val row = ByteArray(it.width * 4)
            for (y in 0 until it.height) {
                plane.buffer.position(y * plane.rowStride)
                plane.buffer.get(row)
                System.arraycopy(row, 0, out, y * it.width * 4, row.size)
            }
            return out
        }
    }

    @Test
    fun theSurfaceShowsTheSamePictureAsTheBitmap() {
        val source = preview12Mp()
        val reader = ImageReader.newInstance(2048, 1536, PixelFormat.RGBA_8888, 3)
        try {
            GlesRenderer(assets).use { renderer ->
                assertTrue("this driver has no window configuration", renderer.displayCapable)
                renderer.attachDisplay(reader.surface)
                val steps = listOf(
                    RenderParams(PointSliders(exposure = 20)),
                    RenderParams(PointSliders(exposure = 20, contrast = 30, shadows = 40), local = LocalSliders(brilliance = 30, definition = 40)),
                    RenderParams(local = LocalSliders(noise = 40), filter = FilterParams(FilterKeys.ALL.first(), 80)),
                    RenderParams(),
                )
                for ((i, params) in steps.withIndex()) {
                    val frame = checkNotNull(renderer.renderLiveSurface(source, params)) { "step $i: ${renderer.displayFailure}" }
                    assertEquals(2048, frame.width)
                    assertEquals(1536, frame.height)
                    val shown = readerBytes(reader)
                    val bitmap = bytes(renderer.renderLive(source, params).bitmap)
                    val worst = shown.indices.maxOf { abs((shown[it].toInt() and 0xff) - (bitmap[it].toInt() and 0xff)) }
                    assertTrue("step $i: the surface differs from the bitmap by $worst steps (upside down or shifted if large)", worst <= 1)
                }
            }
        } finally {
            reader.close()
        }
    }

    @Test
    fun theExportIsTheSameAfterSurfaceRenders() {
        val source = preview12Mp()
        val params = RenderParams(PointSliders(exposure = 25, contrast = 20))
        val reader = ImageReader.newInstance(2048, 1536, PixelFormat.RGBA_8888, 3)
        try {
            GlesRenderer(assets).use { renderer ->
                val before = renderer.render(BitmapTileSource(source), params).output
                renderer.attachDisplay(reader.surface)
                renderer.renderLiveSurface(source, params)
                renderer.renderLiveSurface(source, params.copy(sliders = PointSliders(exposure = 30)))
                renderer.detachDisplay()
                renderer.releasePreviewCaches()
                val after = renderer.render(BitmapTileSource(source), params).output
                assertTrue(bytes(before).contentEquals(bytes(after)))
            }
        } finally {
            reader.close()
        }
    }

    @Test
    fun withoutASurfaceTheBitmapPathTakesOver() {
        val source = preview12Mp()
        GlesRenderer(assets).use { renderer ->
            assertEquals(null, renderer.renderLiveSurface(source, RenderParams()))
            val reader = ImageReader.newInstance(2048, 1536, PixelFormat.RGBA_8888, 3)
            renderer.attachDisplay(reader.surface)
            assertTrue(renderer.hasDisplay)
            renderer.detachDisplay()
            reader.close()
            assertTrue(!renderer.hasDisplay)
            assertEquals(null, renderer.renderLiveSurface(source, RenderParams()))
            assertTrue(renderer.renderLive(source, RenderParams()).bitmap.width > 0)
        }
    }

    /**
     * Both ways measured on the same picture and drag, rendered as drafts like the editor does. Both times include
     * the wait for the GPU (the surface is handed a finished picture); the bitmap path adds the readback and the
     * copy. The surface must be within 33 ms and not slower than the bitmap.
     */
    @Test
    fun aSliderDragOnTheSurfaceIsNotSlowerThanOnTheBitmap() {
        val source = preview12Mp()
        val reader = ImageReader.newInstance(2048, 1536, PixelFormat.RGBA_8888, 3)
        try {
            GlesRenderer(assets).use { renderer ->
                renderer.attachDisplay(reader.surface)
                val base = RenderParams(PointSliders(shadows = 30), local = LocalSliders(brilliance = 20, definition = 30))
                fun drag(onSurface: Boolean): Float {
                    val times = ArrayList<Float>()
                    for (i in 0 until 60) {
                        val params = base.copy(sliders = base.sliders.copy(exposure = (i * 3) % 100 - 50))
                        val t0 = System.nanoTime()
                        // Drafts, as the editor renders them while a slider is dragged.
                        if (onSurface) checkNotNull(renderer.renderLiveSurface(source, params, draft = true)) { renderer.displayFailure ?: "not drawn" }
                        else renderer.renderLive(source, params, draft = true)
                        times += (System.nanoTime() - t0) / 1e6f
                        reader.acquireLatestImage()?.close()
                    }
                    return median(times.drop(5))
                }
                drag(false)
                drag(true)
                val bitmap = drag(false)
                val surface = drag(true)
                Log.i("FructusPerf", "device test drag, both paths: bitmap median=%.1f ms, surface median=%.1f ms".format(bitmap, surface))
                assertTrue("surface $surface ms", surface <= 33f)
                assertTrue("surface $surface ms is slower than bitmap $bitmap ms", surface <= bitmap + 1f)
            }
        } finally {
            reader.close()
        }
    }
}
