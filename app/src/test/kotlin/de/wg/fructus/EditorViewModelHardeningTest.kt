// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.edit.Draft
import de.wg.fructus.core.edit.DraftStore
import de.wg.fructus.core.io.TrimPlan
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * M9 hardening: what a person sees when a file is broken, too large or unsupported (T-SEC-1), and that the
 * draft survives memory pressure (T-MEM-2) and old age (T-PRIV-1).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorViewModelHardeningTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val sessionDir get() = File(app.filesDir, "session")

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun png(size: Int = 16): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    /** A PNG that claims [width] x [height] pixels and then stops: a decompression bomb in miniature. */
    private fun pngBomb(width: Int, height: Int): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val crc = CRC32().apply { update(type.toByteArray()); update(data) }
            return ByteBuffer.allocate(12 + data.size).putInt(data.size).put(type.toByteArray()).put(data).putInt(crc.value.toInt()).array()
        }
        val header = ByteBuffer.allocate(13).putInt(width).putInt(height).put(8).put(6).put(0).put(0).put(0).array()
        // The first bytes of pixel data make the header complete for the decoder; the rest never comes.
        return byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + chunk("IHDR", header) +
            chunk("IDAT", byteArrayOf(0x78, 0x9c.toByte(), 0x63, 0x60))
    }

    private fun openBytes(model: EditorViewModel, name: String, bytes: ByteArray) {
        val uri = Uri.parse("content://de.wg.fructus.test/$name")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        model.open(uri)
        waitFor("message for $name") { model.message != null }
        waitFor("start view") { model.screen == Screen.START }
    }

    private fun draftWithImage(savedAt: Long = System.currentTimeMillis(), name: String = "old.png"): DraftStore {
        val store = DraftStore(sessionDir)
        store.importSource(ByteArrayInputStream(png()), Draft(name, "image/png", savedAt))
        return store
    }

    @Test
    fun anImageWithTooManyPixelsIsRefusedBeforeItIsDecoded() {
        val store = draftWithImage()
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        openBytes(model, "bomb.png", pngBomb(20_000, 20_000))
        assertEquals(R.string.error_too_large, model.message)
        // The old draft is still there.
        assertNotNull(store.load())
        assertEquals("old.png", store.load()?.sourceName)
    }

    @Test
    fun theLimitInTheMessageIsTheLimitInTheCode() {
        val text = app.getString(R.string.error_too_large)
        assertTrue(text, "${de.wg.fructus.core.codec.ImageLimits.MAX_PIXELS / 1_000_000} megapixels" in text)
    }

    @Test
    fun aBrokenJpegSaysTheFileIsDamaged() {
        val model = EditorViewModel(app, SavedStateHandle())
        val broken = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(200) { (it * 7).toByte() }
        openBytes(model, "broken.jpg", broken)
        assertEquals(R.string.error_corrupt, model.message)
        assertFalse(File(sessionDir, "source").exists())
    }

    @Test
    fun anEmptyFileSaysTheFileIsDamaged() {
        val model = EditorViewModel(app, SavedStateHandle())
        openBytes(model, "empty.jpg", ByteArray(0))
        assertEquals(R.string.error_corrupt, model.message)
    }

    @Test
    fun aTextFileSaysTheFormatIsNotSupported() {
        val model = EditorViewModel(app, SavedStateHandle())
        openBytes(model, "notes.jpg", "just some text, not an image".toByteArray())
        assertEquals(R.string.error_format, model.message)
    }

    @Test
    fun pressureAtTheBackgroundLevelReleasesThePhotoAndKeepsTheDraft() {
        val store = draftWithImage()
        val model = EditorViewModel(app, SavedStateHandle(mapOf("editor_open" to true)))
        waitFor("editor open") { model.screen == Screen.EDITOR && model.original != null }

        model.onTrimMemory(TrimPlan.MODERATE)
        assertNull(model.original)
        assertNull(model.preview)
        // T-MEM-2: the draft is on disk and intact.
        assertNotNull(store.load())
        assertEquals(Screen.EDITOR, model.screen)

        model.restoreAfterTrim()
        waitFor("photo back") { model.original != null }
        assertNotNull(store.load())
    }

    @Test
    fun pressureWhileEditingKeepsThePhotoOnScreen() {
        draftWithImage()
        val model = EditorViewModel(app, SavedStateHandle(mapOf("editor_open" to true)))
        waitFor("editor open") { model.screen == Screen.EDITOR && model.original != null }
        model.onTrimMemory(TrimPlan.RUNNING_CRITICAL)
        repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertNotNull(model.original)
    }

    @Test
    fun aDraftOlderThanSevenDaysIsDeletedAtTheNextStart() {
        val eight = 8L * 24 * 60 * 60 * 1000
        draftWithImage(savedAt = System.currentTimeMillis() - eight)
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("notice") { model.message != null }
        assertEquals(R.string.error_draft_expired, model.message)
        assertNull(DraftStore(sessionDir).load())
        assertFalse(File(sessionDir, "source").exists())
        assertNull(model.draftCard)
    }

    @Test
    fun leftoversOfAnExportThatDiedAreRemovedAtTheNextStart() {
        draftWithImage()
        val leftover = File(app.cacheDir, "export/export.jpg.q80").apply { parentFile!!.mkdirs(); writeText("half") }
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        assertFalse(leftover.exists())
    }

    @Test
    fun discardingTheDraftDeletesThePrivateCopy() {
        val store = draftWithImage()
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        model.discardDraft()
        waitFor("copy gone") { !File(sessionDir, "source").exists() }
        assertNull(store.load())
        assertNull(model.draftCard)
        // T-PRIV-1: nothing of the source is left in the app's storage.
        assertTrue(sessionDir.listFiles().orEmpty().isEmpty())
    }

    /** T-PRIV-1: the finished exports hold the edited photo at full size; discarding the draft removes them too. */
    @Test
    fun discardingTheDraftDeletesFinishedExports() {
        draftWithImage()
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        // Only now: the start clears the export folder by itself.
        val export = File(app.cacheDir, "export").apply { mkdirs() }
        listOf("export.jpg", "other.jpg", "before-replace").forEach { File(export, it).writeText("photo") }
        val shared = File(app.cacheDir, "share/x.jpg").apply { parentFile!!.mkdirs(); writeText("photo") }
        model.discardDraft()
        waitFor("empty export folder") { File(app.cacheDir, "export").listFiles().isNullOrEmpty() }
        assertTrue(shared.isFile)
    }

    /** "Close this view and try again" holds: the second opening does not show the cached failure. */
    @Test
    fun aFailedExportIsTriedAgainWhenTheSheetOpensAgain() {
        draftWithImage()
        val model = EditorViewModel(app, SavedStateHandle(mapOf("editor_open" to true)))
        waitFor("editor open") { model.screen == Screen.EDITOR && model.original != null }
        val source = File(sessionDir, "source")
        val bytes = source.readBytes()
        source.delete()
        model.openExport()
        waitFor("failed export") { model.exportSheet?.failed == true }
        model.closeExport()
        source.writeBytes(bytes)
        model.openExport()
        waitFor("second export") { model.exportSheet?.sizeText != null }
        assertEquals(false, model.exportSheet?.failed)
    }
}
