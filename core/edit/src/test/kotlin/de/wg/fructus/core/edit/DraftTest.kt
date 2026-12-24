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
    fun jsonRoundTripKeepsTheSource() {
        val source = SourceRef("content://media/external/images/media/42", SourceKind.MEDIA_STORE, screenshot = true)
        val d = Draft("Screenshot_20261130.png", "image/png", 9L, sampleHistory(), source, session = "s1")
        assertEquals(d, Draft.fromJson(d.toJson()))
        val saf = d.copy(source = SourceRef("content://x.documents/document/1", SourceKind.DOCUMENT, persisted = true))
        assertEquals(saf, Draft.fromJson(saf.toJson()))
    }

    @Test
    fun anotherSessionIsNotOverwritten() {
        val store = DraftStore(tmp.newFolder("session"))
        val first = Draft("a.jpg", "image/jpeg", 1L, session = "one")
        store.importSource(ByteArrayInputStream(byteArrayOf(1)), first)
        assertTrue(store.save(first.copy(savedAt = 2L)))
        // A second window opens another image: a new session.
        val second = Draft("b.jpg", "image/jpeg", 3L, session = "two")
        store.importSource(ByteArrayInputStream(byteArrayOf(2)), second)
        assertFalse(store.save(first.copy(savedAt = 4L)))
        assertEquals(second, store.load())
        assertEquals("two", store.storedSession())
    }

    @Test
    fun version1DraftHasNoSource() {
        val json = """{"version":1,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
            "present":{"auto":false,"values":{}},"past":[],"future":[]}"""
        assertNull(Draft.fromJson(json).source)
    }

    @Test
    fun unknownSourceKindReadsAsOther() {
        val json = """{"version":2,"source":{"name":"a.png","mime":"image/png","uri":"content://a/1","kind":"cloud"},
            "saved_at":5,"present":{"auto":false,"values":{}},"past":[],"future":[]}"""
        assertEquals(SourceKind.OTHER, Draft.fromJson(json).source?.kind)
    }

    @Test
    fun unknownToolsAreSkipped() {
        val json = """{"version":1,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
            "present":{"auto":true,"values":{"exposure":-26,"glow":40}},"past":[],"future":[]}"""
        val d = Draft.fromJson(json)
        assertEquals(-26, d.history.present[Adjustment.EXPOSURE])
        // The switch "auto" of old drafts is gone, and their values count as set by hand.
        assertEquals(0, d.history.present.auto(Adjustment.EXPOSURE))
    }

    @Test
    fun theTwoPartsOfASliderSurvive() {
        val state = EditState.DEFAULT.withParts(Adjustment.EXPOSURE, 90, 40).withParts(Adjustment.SHADOWS, -120, 23)
            .withParts(Adjustment.TINT, 0, 7).with(Adjustment.CLARITY, 12).withFilter("bright", 60)
        val d = Draft("a.jpg", "image/jpeg", 1L, History().commit(state))
        assertEquals(state, Draft.fromJson(d.toJson()).history.present)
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
    fun refreshSwapsTheSourceOnlyWhenTheNewBytesPass() {
        val dir = tmp.newFolder("session")
        val d = Draft("a.jpg", "image/jpeg", 1L, sampleHistory())
        val store = DraftStore(dir)
        store.importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), d)
        assertFalse(store.refreshSource(ByteArrayInputStream(byteArrayOf(9, 9))) { false })
        assertEquals(listOf<Byte>(1, 2, 3), store.sourceFile.readBytes().toList())
        assertTrue(store.refreshSource(ByteArrayInputStream(byteArrayOf(4, 5, 6, 7))) { it.length() == 4L })
        assertEquals(listOf<Byte>(4, 5, 6, 7), store.sourceFile.readBytes().toList())
        // The draft stays, and no half-written file is left.
        assertEquals(d, store.load())
        assertFalse(dir.resolve("source.refresh").exists())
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

    @Test
    fun failedVerifyKeepsTheOldSession() {
        val dir = tmp.newFolder("session")
        val store = DraftStore(dir)
        val old = Draft("a.jpg", "image/jpeg", 1L, session = "one")
        store.importSource(ByteArrayInputStream(byteArrayOf(1)), old)
        val thrown = runCatching {
            store.importSource(ByteArrayInputStream(byteArrayOf(2)), Draft("b.heic", "image/heic", 2L)) { file ->
                assertEquals(listOf<Byte>(2), file.readBytes().toList())
                throw java.io.IOException("unsupported")
            }
        }.exceptionOrNull()
        assertTrue(thrown is java.io.IOException)
        assertEquals(old, store.load())
        assertEquals(listOf<Byte>(1), store.sourceFile.readBytes().toList())
        assertEquals(listOf("draft.json", "source"), dir.list().orEmpty().sorted())
    }

    @Test
    fun filterSurvivesTheRoundTripInEveryStateOfTheHistory() {
        val a = EditState.DEFAULT.withFilter("moody").withFilterStrength(35)
        val h = History().commit(a).commit(a.withFilter("airy")).commit(a.with(Adjustment.EXPOSURE, 5)).undo()
        val d = Draft("a.jpg", "image/jpeg", 3L, h)
        val back = Draft.fromJson(d.toJson())
        assertEquals(d, back)
        assertEquals("airy", back.history.present.filter)
        assertEquals(35, back.history.present.filterStrength)
        assertEquals("moody", back.history.future.single().filter)
    }

    @Test
    fun autoValuesSurviveTheRoundTrip() {
        val s = EditState.DEFAULT.with(Adjustment.EXPOSURE, 18).with(Adjustment.HIGHLIGHTS, -22).with(Adjustment.SHADOWS, 31)
        val d = Draft("a.jpg", "image/jpeg", 3L, History().commit(s))
        val back = Draft.fromJson(d.toJson()).history.present
        assertEquals(s, back)
        assertEquals(-22, back[Adjustment.HIGHLIGHTS])
    }

    @Test
    fun noFilterWritesNoFilterNode() {
        val d = Draft("a.jpg", "image/jpeg", 3L, History().commit(EditState.DEFAULT.with(Adjustment.EXPOSURE, 5)))
        assertFalse(d.toJson().contains("filter"))
        assertNull(Draft.fromJson(d.toJson()).history.present.filter)
    }

    @Test
    fun draftsBeforeVersion3LoadWithoutAFilter() {
        for (v in 1..2) {
            val json = """{"version":$v,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
                "present":{"auto":false,"values":{"exposure":4}},"past":[],"future":[]}"""
            val s = Draft.fromJson(json).history.present
            assertNull(s.filter)
            assertEquals(4, s[Adjustment.EXPOSURE])
        }
    }

    /** Older drafts do not say who set a slider: every value counts as set by hand, also after an Auto. */
    @Test
    fun draftsBeforeVersion4LoadAsSetByHand() {
        for (v in 1..3) for (auto in listOf(true, false)) {
            val json = """{"version":$v,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
                "present":{"auto":$auto,"values":{"exposure":4,"warmth":-9}},"past":[],"future":[]}"""
            val s = Draft.fromJson(json).history.present
            assertEquals(4 to 0, s.hand(Adjustment.EXPOSURE) to s.auto(Adjustment.EXPOSURE))
            assertEquals(-9 to 0, s.hand(Adjustment.WARMTH) to s.auto(Adjustment.WARMTH))
        }
        assertEquals(4, Draft.VERSION)
    }

    @Test
    fun anUnknownFilterKeyLoadsAndSurvivesASave() {
        val json = """{"version":3,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
            "present":{"auto":false,"values":{},"filter":{"key":"from-a-newer-build","strength":55}},"past":[],"future":[]}"""
        val d = Draft.fromJson(json)
        assertEquals("from-a-newer-build", d.history.present.filter)
        assertEquals(55, d.history.present.filterStrength)
        assertEquals(d, Draft.fromJson(d.toJson()))
    }

    @Test
    fun anUnreadableFilterNodeFallsBackToNone() {
        for (node in listOf("\"bold\"", "[1,2]", "{}", "{\"key\":7}", "{\"key\":\"\"}", "null")) {
            val json = """{"version":3,"source":{"name":"a.png","mime":"image/png"},"saved_at":5,
                "present":{"auto":false,"values":{},"filter":$node},"past":[],"future":[]}"""
            assertNull(node, Draft.fromJson(json).history.present.filter)
        }
    }

    @Test
    fun aMissingOrBadStrengthReadsAsFullOrClamped() {
        fun load(strength: String) = Draft.fromJson(
            """{"version":3,"source":{"name":"a","mime":"image/png"},"saved_at":5,
            "present":{"auto":false,"values":{},"filter":{"key":"bold"$strength}},"past":[],"future":[]}""",
        ).history.present
        assertEquals(100, load("").filterStrength)
        assertEquals(100, load(",\"strength\":\"x\"").filterStrength)
        assertEquals(0, load(",\"strength\":-4").filterStrength)
        assertEquals(100, load(",\"strength\":400").filterStrength)
    }

    @Test
    fun verifyResultComesBackAfterTheSwap() {
        val store = DraftStore(tmp.newFolder("session"))
        val d = Draft("b.png", "image/png", 2L)
        val size = store.importSource(ByteArrayInputStream(byteArrayOf(7, 8)), d) { it.length() }
        assertEquals(2L, size)
        assertEquals(d, store.load())
    }

    private val day = 24L * 60 * 60 * 1000

    private fun storeWith(savedAt: Long): DraftStore {
        val store = DraftStore(tmp.newFolder())
        store.importSource(ByteArrayInputStream(byteArrayOf(1, 2, 3)), Draft("a.jpg", "image/jpeg", savedAt))
        return store
    }

    @Test
    fun aDraftOlderThanSevenDaysExpiresWithItsSourceCopy() {
        val store = storeWith(savedAt = 1_000)
        val gone = store.expire(now = 1_000 + 7 * day + 1)
        assertEquals("a.jpg", gone?.sourceName)
        assertNull(store.load())
        assertFalse(store.sourceFile.exists())
    }

    @Test
    fun aYoungerDraftStays() {
        val store = storeWith(savedAt = 1_000)
        assertNull(store.expire(now = 1_000 + 7 * day))
        assertTrue(store.sourceFile.isFile)
        assertEquals("a.jpg", store.load()?.sourceName)
    }

    @Test
    fun anUnreadableDraftExpiresToo() {
        val store = storeWith(savedAt = System.currentTimeMillis())
        store.sourceFile.parentFile!!.resolve("draft.json").writeText("not json")
        store.expire(now = System.currentTimeMillis())
        assertFalse(store.sourceFile.exists())
    }

    @Test
    fun noSessionMeansNothingToExpire() {
        assertNull(DraftStore(tmp.newFolder()).expire(now = Long.MAX_VALUE))
    }
}
