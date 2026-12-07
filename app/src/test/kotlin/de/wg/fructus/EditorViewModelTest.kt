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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
class EditorViewModelTest {
    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    /** A source that cannot be read keeps the old draft on disk and on the start view. */
    @Test
    fun unreadableSourceKeepsTheOldDraft() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = DraftStore(File(app.filesDir, "session"))
        val old = Draft("old.jpg", "image/jpeg", System.currentTimeMillis())
        store.importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), old)

        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        val uri = Uri.parse("content://de.wg.fructus.test/new.jpg")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { throw SecurityException("grant revoked") }
        model.open(uri)
        waitFor("error message") { model.message != null }
        waitFor("draft card again") { model.draftCard != null }

        assertEquals(Screen.START, model.screen)
        assertEquals(R.string.error_read, model.message)
        assertEquals("old.jpg", model.draftCard?.name)
        assertNotNull(store.load())
    }

    /** A copy that breaks off keeps the old draft and leaves no part of the new source behind. */
    @Test
    fun brokenCopyKeepsTheOldDraft() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "session")
        DraftStore(dir).importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), Draft("old.jpg", "image/jpeg", System.currentTimeMillis()))

        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        val uri = Uri.parse("content://de.wg.fructus.test/broken.jpg")
        shadowOf(app.contentResolver).registerInputStream(uri, object : InputStream() {
            override fun read(): Int = throw IOException("connection lost")
        })
        model.open(uri)
        waitFor("error message") { model.message != null }
        waitFor("draft card again") { model.draftCard != null }

        assertEquals(Screen.START, model.screen)
        assertEquals("old.jpg", DraftStore(dir).load()?.sourceName)
        assertEquals("old.jpg", model.draftCard?.name)
        assertEquals(listOf("draft.json", "source"), dir.list().orEmpty().sorted())
    }

    /**
     * An image that arrives on a cold start while the old draft is still loading wins: the stale
     * load neither reopens the old draft nor overrides the error of the new image.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun coldStartOpenBeatsTheStaleDraftLoad() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = DraftStore(File(app.filesDir, "session"))
        // A decodable old image: if the stale load reopened it, the editor would show it.
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        store.importSource(ByteArrayInputStream(png), Draft("old.png", "image/png", System.currentTimeMillis()))
        val uri = Uri.parse("content://de.wg.fructus.test/new.jpg")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { throw SecurityException("grant revoked") }

        // The editor was open when the process died, and the activity opens the intent at once.
        val model = EditorViewModel(app, SavedStateHandle(mapOf("editor_open" to true)))
        model.open(uri)
        waitFor("error message") { model.message != null }
        waitFor("draft card") { model.draftCard != null }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }

        assertEquals(Screen.START, model.screen)
        assertEquals(R.string.error_read, model.message)
        assertEquals("old.png", model.draftCard?.name)
        assertNull("the stale load reopened the old draft", model.original)
    }

    /**
     * A cold start from another app's EDIT intent while a draft exists opens the photo of the intent
     * (decision 2026-12-01, pg6tp8); the old draft stays on the start view's card for later.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun coldStartOpensTheIntentPhotoNotTheDraft() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = DraftStore(File(app.filesDir, "session"))
        fun png(size: Int) = ByteArrayOutputStream().also {
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        store.importSource(ByteArrayInputStream(png(8)), Draft("old.png", "image/png", System.currentTimeMillis()))
        val uri = Uri.parse("content://de.wg.fructus.test/new.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png(16)))

        val model = EditorViewModel(app, SavedStateHandle())
        model.open(uri)
        waitFor("the photo of the intent") { model.original != null }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }

        assertEquals(Screen.EDITOR, model.screen)
        assertEquals(16, model.original?.width)
        assertEquals("new.png", store.load()?.sourceName)
    }

    /** A second window that opens another image ends this window's session instead of mixing them. */
    @Test
    fun secondWindowEndsTheFirstSession() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = DraftStore(File(app.filesDir, "session"))
        store.importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), Draft("first.jpg", "image/jpeg", System.currentTimeMillis(), session = "one"))
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        model.openDraft()
        assertEquals(Screen.EDITOR, model.screen)

        store.importSource(ByteArrayInputStream(byteArrayOf(4, 5, 6)), Draft("second.jpg", "image/jpeg", System.currentTimeMillis(), session = "two"))
        model.checkSession()
        waitFor("message") { model.message != null }
        waitFor("start view with the new draft") { model.screen == Screen.START && model.draftCard?.name == "second.jpg" }

        assertEquals(R.string.error_replaced_elsewhere, model.message)
        assertEquals("second.jpg", model.draftCard?.name)
        assertEquals("two", store.storedSession())
    }
}
