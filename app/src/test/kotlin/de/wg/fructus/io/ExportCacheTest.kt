// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExportCacheTest {
    private val started = LinkedHashMap<String, CompletableDeferred<ExportOutcome>>()
    private val discarded = ArrayList<String>()
    private val cache = ExportCache({ _, name -> CompletableDeferred<ExportOutcome>().also { started[name] = it } }, { discarded += it })
    private val optimal = ExportOptions()
    private fun smaller(value: Int) = optimal.copy(quality = ExportQuality.Smaller(value))

    private fun finish(name: String) {
        started.getValue(name).complete(ExportOutcome(ExportedFile(File("$name.jpg"), ImageFormat.JPEG, "a.jpg", 1, hasGainmap = false, canKeepHdr = false)))
    }

    @Test
    fun theSameChoiceIsExportedOnce() {
        val first = cache.get("edit", optimal)
        assertSame("still running", first, cache.get("edit", optimal))
        finish("export-1")
        cache.get("edit", smaller(80))
        assertSame("finished", first, cache.get("edit", optimal))
        assertEquals(listOf("export-1", "export-2"), started.keys.toList())
        assertTrue(discarded.isEmpty())
    }

    @Test
    fun anotherEditDropsEverything() {
        val first = cache.get("edit", optimal)
        cache.get("edit", smaller(80))
        finish("export-1")
        assertNotSame(first, cache.get("next edit", optimal))
        assertEquals(listOf("export-1", "export-2"), discarded)
        assertTrue("a running export stops", started.getValue("export-2").isCancelled)
    }

    @Test
    fun aFailedExportIsTriedAgain() {
        cache.get("edit", optimal)
        started.getValue("export-1").complete(ExportOutcome(null, FailureKind.SPACE))
        cache.get("edit", optimal)
        assertEquals(listOf("export-1", "export-2"), started.keys.toList())
        assertEquals(listOf("export-1"), discarded)
    }

    @Test
    fun trimStopsWhatNobodyWantsAndKeepsTheLatestFiles() {
        for (value in listOf(50, 60, 70, 80)) cache.get("edit", smaller(value))
        for (i in 1..3) finish("export-$i")
        cache.get("edit", optimal)
        cache.get("edit", smaller(50)) // asked for again, so 60 is the oldest now
        cache.trim(setOf(optimal), finished = 3)
        assertTrue("80 still ran", started.getValue("export-4").isCancelled)
        assertEquals(setOf("export-4", "export-2"), discarded.toSet())
        assertTrue(cache.running)
        cache.trim(setOf(optimal), finished = 1)
        assertEquals(setOf("export-1", "export-2", "export-3", "export-4"), discarded.toSet())
        assertFalse(started.getValue("export-5").isCancelled)
    }

    @Test
    fun trimNeverDropsWhatIsWanted() {
        for (value in listOf(50, 60, 70)) cache.get("edit", smaller(value))
        for (i in 1..3) finish("export-$i")
        cache.trim(setOf(smaller(50), smaller(60), smaller(70)), finished = 1)
        assertTrue(discarded.isEmpty())
    }
}
