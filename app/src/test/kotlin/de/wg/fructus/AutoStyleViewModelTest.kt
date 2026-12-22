// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.Draft
import de.wg.fructus.core.edit.DraftStore
import de.wg.fructus.ui.AutoStyle
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** The Auto style in the view model; the GPU measurement is replaced, Bright sets Contrast to 1 and Rich to 2. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutoStyleViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** The styles measured, in order. */
    private val measured = ArrayList<AutoStyle>()

    /** A measurement started before this completes waits for it. */
    private var gate = CompletableDeferred(Unit)

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun png() = ByteArrayOutputStream().also {
        Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun model(saved: SavedStateHandle = SavedStateHandle()) = EditorViewModel(app, saved).also { model ->
        model.computeAuto = { _, _, style ->
            measured.add(style)
            gate.await()
            mapOf(Adjustment.CONTRAST.key to if (style == AutoStyle.BRIGHT) 1 else 2)
        }
    }

    private fun open(model: EditorViewModel) {
        val uri = Uri.parse("content://de.wg.fructus.test/photo.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png()))
        model.open(uri)
        waitFor("the photo") { model.original != null }
    }

    private fun EditorViewModel.contrast() = controller.live[Adjustment.CONTRAST]

    @Test
    fun richIsTheDefaultAndAChoiceStays() {
        val first = model()
        assertEquals(AutoStyle.RICH, first.autoStyle)
        first.chooseAutoStyle(AutoStyle.BRIGHT)
        assertEquals(AutoStyle.BRIGHT, model().autoStyle)
    }

    /** The settings page only keeps the choice; the next tap on Auto uses it. */
    @Test
    fun aChoiceOnThePageLeavesThePhotoAlone() {
        val model = model()
        open(model)
        model.chooseAutoStyle(AutoStyle.BRIGHT)
        assertTrue(measured.isEmpty())
        assertTrue(model.controller.live.isDefault)
        model.auto()
        waitFor("Auto") { model.contrast() == 1 }
        assertEquals(listOf(AutoStyle.BRIGHT), measured)
    }

    /** The menu applies the style at once, also on top of an earlier Auto. */
    @Test
    fun aChoiceInTheMenuAppliesAutoAgain() {
        val model = model()
        open(model)
        model.auto()
        waitFor("Auto in Rich") { model.contrast() == 2 }
        model.applyAutoStyle(AutoStyle.BRIGHT)
        waitFor("Auto in Bright") { model.contrast() == 1 }
        assertEquals(AutoStyle.BRIGHT, model.autoStyle)
        assertEquals(2, model.controller.history.past.size)
    }

    /** A tap still measuring when the style changes does not deliver the old one. */
    @Test
    fun aMeasurementOfTheOldStyleIsDropped() {
        val model = model()
        open(model)
        gate = CompletableDeferred()
        model.auto()
        model.applyAutoStyle(AutoStyle.BRIGHT)
        assertTrue(model.controller.live.isDefault)
        gate.complete(Unit)
        waitFor("Auto in Bright") { model.contrast() == 1 }
        assertEquals(listOf(AutoStyle.RICH, AutoStyle.BRIGHT), measured)
        assertEquals(1, model.controller.history.past.size)
    }

    @Test
    fun theSettingsPageSurvivesProcessDeath() {
        val source = DraftStore(File(app.filesDir, "session"))
        source.importSource(ByteArrayInputStream(png()), Draft("a.png", "image/png", System.currentTimeMillis()))
        val model = model(SavedStateHandle(mapOf("editor_open" to true, "settings_open" to true)))
        waitFor("the photo") { model.original != null }
        assertEquals(Screen.EDITOR, model.screen)
        assertTrue(model.settingsOpen)
    }

    /** Another photo and the start view show the editor again, never the page left open before. */
    @Test
    fun aNewPhotoClosesTheSettingsPage() {
        val saved = SavedStateHandle()
        val model = model(saved)
        open(model)
        model.openSettings()
        assertTrue(model.settingsOpen)
        assertEquals(true, saved.get<Boolean>("settings_open"))
        open(model)
        assertFalse(model.settingsOpen)
        model.openSettings()
        model.close()
        assertFalse(model.settingsOpen)
    }
}
