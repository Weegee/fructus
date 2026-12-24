// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.RenderException
import de.wg.fructus.core.render.RenderParams
import de.wg.fructus.ui.Area
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** Athletic in the view model; the GPU is replaced: the photo "measures" as Exposure 20 and Warmth -6. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilterValuesViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var measured = 0
    private val previews = CopyOnWriteArrayList<RenderParams>()
    private val exports = CopyOnWriteArrayList<RenderParams>()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            // Without a UI nothing else tells the preview loop that the edit changed.
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun model(saved: SavedStateHandle = SavedStateHandle()) = EditorViewModel(app, saved).also { model ->
        model.computeFilterValues = { _, filter ->
            assertTrue("exposure" in filter.sliders)
            measured++
            mapOf(Adjustment.EXPOSURE.key to 20, Adjustment.WARMTH.key to -6)
        }
        model.onPreviewRender = { previews.add(it) }
        model.renderExport = { bitmap, params ->
            exports.add(params)
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        }
    }

    private fun open(model: EditorViewModel) {
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val uri = Uri.parse("content://de.wg.fructus.test/photo.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png))
        model.open(uri)
        waitFor("the photo") { model.original != null }
    }

    private fun RenderParams.exposureAndWarmth() = sliders.exposure to sliders.warmth

    private fun export(model: EditorViewModel): RenderParams {
        val before = exports.size
        model.openExport()
        waitFor("the export") { exports.size > before && model.exportSheet?.sizeText != null }
        model.closeExport()
        return exports.last()
    }

    @Test
    fun athleticSetsNothingOfThePersonAndPreviewAndExportAgree() {
        val model = model()
        open(model)
        model.controller.step(Adjustment.EXPOSURE, 1)
        val own = model.controller.live[Adjustment.EXPOSURE]
        assertEquals(0, measured)
        model.controller.selectFilter("athletic")
        waitFor("the preview") { previews.lastOrNull()?.filter?.key == "athletic" }
        assertEquals(own + 20 to -6, previews.last().exposureAndWarmth())
        assertEquals(own, model.controller.live[Adjustment.EXPOSURE])
        assertEquals(0, model.controller.live[Adjustment.WARMTH])
        assertEquals(previews.last(), export(model))

        model.controller.setFilterStrength(50)
        waitFor("half strength") { previews.last().filter.strength == 50 }
        assertEquals(own + 10 to -3, previews.last().exposureAndWarmth())
        assertEquals(previews.last(), export(model))

        model.controller.setFilterStrength(0)
        waitFor("no strength") { previews.last().filter.strength == 0 }
        assertEquals(own to 0, previews.last().exposureAndWarmth())

        model.controller.undo()
        model.controller.undo()
        model.controller.undo()
        waitFor("no filter") { previews.last().filter.key == null }
        assertEquals(own to 0, previews.last().exposureAndWarmth())
        assertEquals("the photo is measured once", 1, measured)
    }

    /** Auto, then Bright: preview and export show Bright alone; Auto is back without it, and says why it waits. */
    @Test
    fun autoAndAComputingFilterDoNotAddUp() {
        val model = model()
        model.computeAuto = { _, _ -> mapOf(Adjustment.EXPOSURE.key to 11, Adjustment.WARMTH.key to 5) }
        open(model)
        model.auto()
        waitFor("Auto") { model.controller.live[Adjustment.EXPOSURE] == 11 }
        model.controller.selectFilter("bright")
        waitFor("the preview") { previews.lastOrNull()?.filter?.key == "bright" }
        assertEquals(20 to -6, previews.last().exposureAndWarmth())
        assertEquals(previews.last(), export(model))
        val before = model.controller.history
        model.autoOutcomeShown()
        model.auto()
        waitFor("the answer") { model.autoOutcome != null }
        assertEquals("bright", model.autoOutcome?.blockedBy)
        assertEquals(before, model.controller.history)
        model.controller.undo()
        waitFor("no filter") { previews.last().filter.key == null }
        assertEquals(11 to 5, previews.last().exposureAndWarmth())
        assertEquals(previews.last(), export(model))
    }

    @Test
    fun theTileInTheStripHasTheSlidersToo() {
        val model = model()
        open(model)
        model.controller.selectArea(Area.FILTER)
        waitFor("the measurement") { measured == 2 }
        model.controller.selectFilter("athletic")
        waitFor("the preview") { previews.lastOrNull()?.filter?.key == "athletic" }
        assertEquals(20 to -6, previews.last().exposureAndWarmth())
        assertEquals("once for each filter that computes", 2, measured)
    }

    @Test
    fun aDraftWithAthleticReopensTheSame() {
        val first = model()
        open(first)
        first.controller.selectFilter("athletic")
        first.controller.setFilterStrength(50)
        waitFor("half strength") { previews.lastOrNull()?.filter?.strength == 50 }
        val shown = previews.last()
        first.close()
        waitFor("draft card") { first.draftCard != null }

        previews.clear()
        val second = model()
        waitFor("the old draft") { second.draftCard != null }
        second.openDraft()
        waitFor("the preview again") { previews.lastOrNull()?.filter?.key == "athletic" }
        assertEquals(shown, previews.last())
        assertEquals(0, second.controller.live[Adjustment.EXPOSURE])
        assertEquals(shown, export(second))
    }

    @Test
    fun aMeasurementThatFailsIsTriedAgain() {
        val model = model()
        model.computeFilterValues = { _, _ ->
            measured++
            if (measured == 1) throw RenderException("no GPU")
            mapOf(Adjustment.EXPOSURE.key to 20)
        }
        open(model)
        model.controller.selectFilter("athletic")
        waitFor("the preview without the sliders") { previews.lastOrNull()?.filter?.key == "athletic" }
        assertEquals(0, previews.last().sliders.exposure)
        val exported = export(model)
        assertEquals(20, exported.sliders.exposure)
        waitFor("the preview with the sliders") { previews.last().sliders.exposure == 20 }
        assertEquals(exported, previews.last())
        assertEquals(2, measured)
    }

    @Test
    fun tooLittleMemoryForTheMeasurementShowsTheFilterWithoutItsSliders() {
        val model = model()
        model.computeFilterValues = { _, _ -> throw OutOfMemoryError("test") }
        open(model)
        model.controller.selectFilter("athletic")
        waitFor("the preview without the sliders") { previews.lastOrNull()?.filter?.key == "athletic" }
        assertEquals(0, previews.last().sliders.exposure)
    }

    @Test
    fun aFilterWithoutAModelMeasuresNothing() {
        val model = model()
        open(model)
        model.controller.selectFilter("sunny")
        waitFor("the preview") { previews.lastOrNull()?.filter?.key == "sunny" }
        assertEquals(model.controller.live.toRenderParams(ImageSize(16, 16)), previews.last())
        assertEquals(0, measured)
    }
}
