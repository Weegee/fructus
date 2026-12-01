// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Debug tool, skipped unless asked for with `-e trace true`: writes every pass of three local-slider cases as raw
 * floats (width, height as Int32, then RGBA Float32, little endian) to `files/trace/` of the test app, to
 * compare with Mesa (`bench/trace_passes.py`) and find the first pass that differs. Run it with
 * `adb shell am instrument -w -e trace true -e class de.wg.fructus.core.render.TraceDeviceTest
 * de.wg.fructus.core.render.test/androidx.test.runner.AndroidJUnitRunner` and fetch the files with
 * `adb exec-out run-as de.wg.fructus.core.render.test tar -c -C files trace`.
 */
@RunWith(AndroidJUnit4::class)
class TraceDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().context

    @Test
    fun trace() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("trace") == "true")
        val root = File(context.filesDir, "trace").apply { deleteRecursively(); mkdirs() }
        GlesRenderer(context.assets).use { r ->
            run(r, root, "gradient", "sbd", RenderParams(
                sliders = PointSliders(exposure = 8, shadows = 60),
                local = LocalSliders(brilliance = -50, definition = 100)), EXPORT_TILE)
            run(r, root, "patches", "sbd", RenderParams(
                sliders = PointSliders(exposure = 8, shadows = 60),
                local = LocalSliders(brilliance = -50, definition = 100)), EXPORT_TILE)
            run(r, root, "detail", "tiled", RenderParams(
                sliders = PointSliders(shadows = 100),
                spatial = SpatialSliders(sharpness = 40),
                local = LocalSliders(brilliance = 50, definition = 60)), 300)
        }
    }

    private fun run(r: GlesRenderer, root: File, image: String, case: String, params: RenderParams, tile: Int) {
        val dir = File(root, "$image--$case").apply { mkdirs() }
        val bitmap = context.assets.open("input/$image.png").use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = false })!!
        }
        var n = 0
        r.trace = { name, w, h, data ->
            val bb = ByteBuffer.allocate(8 + data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(w).putInt(h)
            bb.asFloatBuffer().put(data)
            File(dir, "%03d_%s.f32".format(n++, name.replace(':', '_'))).writeBytes(bb.array())
        }
        r.render(BitmapTileSource(bitmap), params, tile = tile, keepLinear = true)
        r.trace = null
    }
}
