// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IoSlotsTest {
    @Test
    fun anOldExportDoesNotDelayOpeningOrTheDraft() = runBlocking<Unit> {
        val slots = IoSlots()
        val exportRunning = CountDownLatch(1)
        val exportGate = CountDownLatch(1)
        val export = async(slots.export) {
            exportRunning.countDown()
            exportGate.await(30, TimeUnit.SECONDS) // an encode that takes seconds
        }
        assertTrue(exportRunning.await(5, TimeUnit.SECONDS))
        // Opening a photo and the draft write run while the export still holds its slot.
        val opened = withContext(slots.session) { "opened" }
        val saved = withContext(slots.session) { "saved" }
        assertEquals(listOf("opened", "saved"), listOf(opened, saved))
        assertTrue("the export is still running", export.isActive)
        exportGate.countDown()
        export.await()
    }

    @Test
    fun draftWritesKeepTheirOrder() = runBlocking<Unit> {
        val slots = IoSlots()
        val written = java.util.Collections.synchronizedList(ArrayList<Int>())
        val jobs = (1..50).map { n ->
            async(slots.session) {
                // One slot: no two of these overlap, so the sleep cannot reorder them.
                if (n % 7 == 0) Thread.sleep(2)
                written += n
            }
        }
        jobs.forEach { it.await() }
        assertEquals((1..50).toList(), written)
    }

    @Test
    fun exportsRunOneAfterTheOther() = runBlocking<Unit> {
        val slots = IoSlots()
        val running = java.util.concurrent.atomic.AtomicInteger(0)
        val most = java.util.concurrent.atomic.AtomicInteger(0)
        (1..6).map {
            async(slots.export) {
                most.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
                Thread.sleep(5)
                running.decrementAndGet()
            }
        }.forEach { it.await() }
        assertEquals("each export holds a full-size photo, so they never overlap", 1, most.get())
    }
}
