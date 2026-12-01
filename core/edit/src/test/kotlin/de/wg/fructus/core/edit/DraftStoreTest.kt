// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

/** Part files that a kill during an import or a save left behind (T-PRIV-1). */
class DraftStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun leftoverPartFilesGoAtExpiryWithoutASession() {
        val dir = tmp.newFolder("session")
        File(dir, "source.part").writeText("half a photo")
        File(dir, "draft.json.part").writeText("{")
        assertNull(DraftStore(dir).expire(now = 0))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun leftoverPartFilesGoAtExpiryBesideAYoungDraft() {
        val dir = tmp.newFolder("session")
        val store = DraftStore(dir)
        val draft = Draft("a.jpg", "image/jpeg", 10L, session = "one")
        store.importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), draft)
        val part = File(dir, "source.part").apply { writeText("half a photo") }
        assertNull(store.expire(now = 20L))
        assertFalse(part.exists())
        assertEquals(draft, store.load())
    }
}
