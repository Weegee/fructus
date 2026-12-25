// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.io.TrimPlan
import de.wg.fructus.io.ExportOptions
import de.wg.fructus.ui.ExportSheetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Which exports the view model makes and which files it takes again; the GPU is replaced by a copy of the bitmap. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportReuseTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val renders = AtomicInteger()

    private fun turn() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            turn()
        }
    }

    private fun open(): EditorViewModel {
        val model = EditorViewModel(app, SavedStateHandle())
        model.renderExport = { bitmap, _ ->
            renders.incrementAndGet()
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        }
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val uri = Uri.parse("content://de.wg.fructus.test/photo.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png))
        model.open(uri)
        waitFor("the photo") { model.original != null }
        return model
    }

    /** Runs [block], waits until the sizes are there and returns how many full-size pictures it took. */
    private fun rendersOf(model: EditorViewModel, other: Boolean = true, block: () -> Unit): Int {
        val before = renders.get()
        block()
        waitFor("the sizes") { model.exportSheet?.let { it.sizeText != null && (!other || presetSizes(it)) } == true }
        repeat(5) { turn() }
        return renders.get() - before
    }

    /** The sizes of the presets that are not picked. */
    private fun presetSizes(sheet: ExportSheetState): Boolean =
        (sheet.options.quality == ExportQuality.Optimal || sheet.optimalSizeText != null) &&
            (sheet.options.quality == ExportQuality.SMALLER || sheet.smallerSizeText != null)

    private fun exportFiles() = File(app.cacheDir, "export").listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun goingBackToAChoiceTakesItsFinishedFile() {
        val model = open()
        model.controller.step(Adjustment.CONTRAST, 5)
        assertEquals("open the sheet", 1, rendersOf(model, other = false) { model.openExport() })
        assertEquals("open Format and size", 1, rendersOf(model) { model.formatPageOpened() })
        val optimal = model.exportSheet!!.options
        fun smaller(value: Int) = optimal.copy(quality = ExportQuality.Level(value))
        fun pick(options: ExportOptions) = rendersOf(model) { model.setOptions(options) }
        assertEquals("Smaller, whose size is on screen", 0, pick(smaller(80)))
        assertEquals("80 to 70", 1, pick(smaller(70)))
        assertEquals("70 to 60", 1, pick(smaller(60)))
        assertEquals("back to Optimal", 0, pick(optimal))
        assertEquals("remove the location", 1, pick(optimal.copy(removeLocation = true)))
        assertEquals("keep the location", 0, pick(optimal))
        assertTrue("${exportFiles()}", exportFiles().size <= 4)

        model.closeExport()
        assertEquals("open it again", 0, rendersOf(model, other = false) { model.openExport() })
        model.closeExport()
        model.controller.step(Adjustment.CONTRAST, 1)
        assertEquals("after another edit", 1, rendersOf(model, other = false) { model.openExport() })
        waitFor("the files of the edit before are gone") { exportFiles().size == 1 }
    }

    /** A choice made while another size is still being worked out must not show that size as its own. */
    @Test
    fun aQuickChangeShowsTheSizeOfWhatIsChosen() {
        val model = open()
        model.controller.step(Adjustment.CONTRAST, 5)
        model.openExport()
        model.formatPageOpened()
        val optimal = model.exportSheet!!.options
        model.setOptions(optimal.copy(quality = ExportQuality.Level(80)))
        model.setOptions(optimal)
        waitFor("the sizes") { model.exportSheet?.let { it.sizeText != null && it.smallerSizeText != null } == true }
        assertEquals(optimal, model.exportSheet!!.options)
        assertEquals(2, renders.get())
    }

    @Test
    fun memoryPressureKeepsOnlyTheFileInUse() {
        val model = open()
        model.controller.step(Adjustment.CONTRAST, 5)
        rendersOf(model, other = false) { model.openExport() }
        rendersOf(model) { model.formatPageOpened() }
        assertEquals(2, exportFiles().size)
        model.onTrimMemory(TrimPlan.RUNNING_LOW)
        waitFor("one file") { exportFiles().size == 1 }
        assertEquals("the export in use stays", 0, rendersOf(model, other = false) { model.openExport() })
    }
}
