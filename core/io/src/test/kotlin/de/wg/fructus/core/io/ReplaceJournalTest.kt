// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReplaceJournalTest {
    private fun dir(): File = Files.createTempDirectory("journal").toFile().also { it.deleteOnExit() }

    @Test
    fun nothingIsPendingBeforeAnyReplace() {
        assertNull(ReplaceJournal(dir()).pending())
    }

    @Test
    fun aReplaceThatNeverEndedIsFoundWithItsBackup() {
        val d = dir()
        val journal = ReplaceJournal(d)
        journal.backup.apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1, 2, 3))
        journal.begin("content://media/external/images/media/42")
        // The process dies here. The next start reads the note from disk.
        val found = ReplaceJournal(d).pending()
        assertNotNull(found)
        assertEquals("content://media/external/images/media/42", found!!.uri)
        assertEquals(3L, found.backup.length())
    }

    @Test
    fun aFinishedReplaceLeavesNothingPending() {
        val journal = ReplaceJournal(dir())
        journal.backup.apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1))
        journal.begin("content://x/1")
        journal.end()
        assertNull(journal.pending())
    }

    @Test
    fun aNoteWithoutBackupIsNotActionable() {
        val journal = ReplaceJournal(dir())
        journal.begin("content://x/1")
        assertNull(journal.pending())
    }

    @Test
    fun clearRemovesNoteAndBackup() {
        val journal = ReplaceJournal(dir())
        journal.backup.apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1))
        journal.begin("content://x/1")
        journal.clear()
        assertNull(journal.pending())
        assertFalse(journal.backup.exists())
    }
}
