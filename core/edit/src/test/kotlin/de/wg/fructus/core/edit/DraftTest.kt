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

class DraftTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun sampleHistory(): History {
        var h = History()
        var s = EditState.DEFAULT
        for (i in 1..30) {
            s = s.with(Adjustment.entries[i % Adjustment.entries.size], i * 3 - 45)
            h = h.commit(s)
        }
        return h.undo().undo().undo()
    }

    @Test
    fun jsonRoundTripKeepsTheWholeHistory() {
        val d = Draft("PXL_20261128_090712 \"copy\".jpg", "image/jpeg", 1_764_490_440_000L, sampleHistory())
        assertEquals(d, Draft.fromJson(d.toJson()))
    }

    @Test
    fun unknownToolsAreSkipped() {
        val json = """{"version":1,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
            "present":{"auto":true,"values":{"exposure":-26,"glow":40}},"past":[],"future":[]}"""
        val d = Draft.fromJson(json)
        assertEquals(-26, d.history.present[Adjustment.EXPOSURE])
        assertTrue(d.history.present.auto)
    }

    @Test(expected = IllegalArgumentException::class)
    fun newerVersionIsRefused() {
        Draft.fromJson("""{"version":99,"source":{},"present":{}}""")
    }

    @Test
    fun storeSurvivesANewInstance() {
        val dir = tmp.newFolder("session")
        val d = Draft("a.webp", "image/webp", 7L, sampleHistory())
        DraftStore(dir).importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), d)
        val again = DraftStore(dir)
        assertEquals(d, again.load())
        assertEquals(listOf<Byte>(1, 2, 3), again.sourceFile.readBytes().toList())
    }

    @Test
    fun brokenOrMissingDraftLoadsAsNull() {
        val dir = tmp.newFolder("session")
        val store = DraftStore(dir)
        assertNull(store.load())
        store.importSource(ByteArrayInputStream(byteArrayOf(9)), Draft("a.jpg", "image/jpeg", 1L))
        dir.resolve("draft.json").writeText("{\"version\":1,")
        assertNull(store.load())
    }

    @Test
    fun clearRemovesTheCopy() {
        val dir = tmp.newFolder("session")
        val store = DraftStore(dir)
        store.importSource(ByteArrayInputStream(byteArrayOf(9)), Draft("a.jpg", "image/jpeg", 1L))
        store.clear()
        assertFalse(store.sourceFile.exists())
        assertNull(store.load())
    }
}
