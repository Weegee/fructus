// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.edit.Draft
import de.wg.fructus.core.edit.DraftStore
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.io.ExportOptions
import de.wg.fructus.io.FakeDocuments
import de.wg.fructus.io.FakeMedia
import de.wg.fructus.io.Preferences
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

/** The settings page in the view model: the choices, what they do to exports, and the page itself. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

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

    /** The options each export ran with cannot be seen from outside, but the sheet names them. */
    private fun model(saved: SavedStateHandle = SavedStateHandle()) = EditorViewModel(app, saved)

    private fun EditorViewModel.sheetOptions(): ExportOptions {
        openExport()
        return exportSheet!!.options.also { closeExport() }
    }

    private fun open(model: EditorViewModel) {
        val uri = Uri.parse("content://de.wg.fructus.test/photo.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png()))
        model.open(uri)
        waitFor("the photo") { model.original != null }
    }

    @Test
    fun aChoiceStaysAcrossStarts() {
        val chosen = Preferences(CopyFolder.Camera, ExportQuality.Level(60), removeLocation = true)
        model().choose(chosen)
        assertEquals(chosen, model().preferences)
    }

    /** The sheet starts with the settings; what is changed there holds for this photo only. */
    @Test
    fun theSheetStartsWithTheSettingsForEveryPhoto() {
        val model = model()
        model.choose(Preferences(CopyFolder.Camera, ExportQuality.Level(60), removeLocation = true))
        open(model)
        model.openExport()
        assertEquals(CopyFolder.Camera, model.exportSheet!!.folder)
        assertEquals(ExportOptions(ExportQuality.Level(60), removeLocation = true), model.exportSheet!!.options)
        model.setOptions(ExportOptions(ExportQuality.Optimal, keepHdr = false))
        model.closeExport()
        assertEquals("the same photo", ExportOptions(ExportQuality.Optimal, keepHdr = false), model.sheetOptions())
        open(model)
        assertEquals("another photo", ExportOptions(ExportQuality.Level(60), removeLocation = true), model.sheetOptions())
    }

    /** A choice reaches the open photo too, and leaves alone what was picked for it otherwise. */
    @Test
    fun aChoiceReachesTheOpenPhoto() {
        val model = model()
        open(model)
        model.openExport()
        model.setOptions(ExportOptions(ExportQuality.Level(40)))
        model.closeExport()
        model.choose(model.preferences.copy(removeLocation = true))
        assertEquals(ExportOptions(ExportQuality.Level(40), removeLocation = true), model.sheetOptions())
        assertTrue("settings change no picture", model.controller.live.isDefault)
    }

    /** A new folder lets go of the grant of the one before. */
    @Test
    fun leavingAPickedFolderReleasesItsGrant() {
        val documents = FakeDocuments.register()
        documents.folder("trips")
        documents.folder("scans")
        val model = model()
        model.pickFolder(documents.tree("trips"))
        waitFor("the folder") { model.preferences.folder.path == "Folder trips" }
        model.pickFolder(documents.tree("scans"))
        waitFor("the other folder") { model.preferences.folder.path == "Folder scans" }
        assertEquals(listOf(documents.tree("scans")), app.contentResolver.persistedUriPermissions.map { it.uri })
        model.pickFolder(null)
        assertEquals("the picker was left", "Folder scans", model.preferences.folder.path)
        model.choose(model.preferences.copy(folder = CopyFolder.DEFAULT))
        assertTrue(app.contentResolver.persistedUriPermissions.isEmpty())
    }

    /** The message names the folder the copy went to, and says so when it is not the chosen one. */
    @Test
    fun savingNamesTheRealFolder() {
        val documents = FakeDocuments.register()
        FakeMedia.register()
        documents.folder("trips")
        val model = model()
        model.pickFolder(documents.tree("trips"))
        waitFor("the folder") { model.preferences.folder.path == "Folder trips" }
        open(model)
        model.openExport()
        waitFor("the export") { model.exportSheet?.sizeText != null }
        model.saveCopy()
        waitFor("the copy") { model.message != null }
        assertEquals(R.string.export_saved, model.message)
        assertEquals("Saved as a copy in Folder trips.", app.getString(model.message!!, *model.messageArgs.toTypedArray()))
        model.message = null
        documents.folder("trips").deleteRecursively()
        model.openExport()
        waitFor("the folder is missed") { !model.folderAvailable && model.exportSheet?.folderAvailable == false }
        waitFor("the export") { model.exportSheet?.sizeText != null }
        model.saveCopy()
        waitFor("the copy") { model.message != null }
        assertEquals(R.string.export_saved_fallback, model.message)
        assertEquals("Saved as a copy in Pictures/Fructus, because Folder trips is unavailable.",
            app.getString(model.message!!, *model.messageArgs.toTypedArray()))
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
