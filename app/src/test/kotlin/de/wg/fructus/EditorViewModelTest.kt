// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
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
import java.io.ByteArrayInputStream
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
        val old = Draft("old.jpg", "image/jpeg", 1L)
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

    /** A copy that breaks off leaves no draft and no part of the new source behind. */
    @Test
    fun brokenCopyLeavesNothingBehind() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "session")
        DraftStore(dir).importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), Draft("old.jpg", "image/jpeg", 1L))

        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        val uri = Uri.parse("content://de.wg.fructus.test/broken.jpg")
        shadowOf(app.contentResolver).registerInputStream(uri, object : InputStream() {
            override fun read(): Int = throw IOException("connection lost")
        })
        model.open(uri)
        waitFor("error message") { model.message != null }
        waitFor("no draft card") { model.draftCard == null }

        assertEquals(Screen.START, model.screen)
        assertNull(DraftStore(dir).load())
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    /** A second window that opens another image ends this window's session instead of mixing them. */
    @Test
    fun secondWindowEndsTheFirstSession() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = DraftStore(File(app.filesDir, "session"))
        store.importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), Draft("first.jpg", "image/jpeg", 1L, session = "one"))
        val model = EditorViewModel(app, SavedStateHandle())
        waitFor("draft card") { model.draftCard != null }
        model.openDraft()
        assertEquals(Screen.EDITOR, model.screen)

        store.importSource(ByteArrayInputStream(byteArrayOf(4, 5, 6)), Draft("second.jpg", "image/jpeg", 2L, session = "two"))
        model.checkSession()
        waitFor("message") { model.message != null }
        waitFor("start view with the new draft") { model.screen == Screen.START && model.draftCard?.name == "second.jpg" }

        assertEquals(R.string.error_replaced_elsewhere, model.message)
        assertEquals("second.jpg", model.draftCard?.name)
        assertEquals("two", store.storedSession())
    }
}
