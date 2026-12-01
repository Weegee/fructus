// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The surface goes away without the main thread waiting for the render thread. */
class SurfaceHandoffTest {
    private val thread = Executors.newSingleThreadExecutor()

    @After
    fun stop() {
        thread.shutdownNow()
    }

    /** Keeps the render thread busy, as a long frame does, until [release] is called. */
    private class Busy(thread: java.util.concurrent.Executor) {
        private val started = CountDownLatch(1)
        private val gate = CountDownLatch(1)

        init {
            thread.execute {
                started.countDown()
                gate.await(10, TimeUnit.SECONDS)
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
        }

        fun release() = gate.countDown()
    }

    @Test
    fun leavingReturnsAtOnceWhileTheRenderThreadIsBusy() {
        val busy = Busy(thread)
        val handoff = SurfaceHandoff(thread)
        val released = CountDownLatch(1)
        val before = System.nanoTime()
        handoff.leave { released.countDown() }
        val tookMs = (System.nanoTime() - before) / 1_000_000
        assertTrue("leave took $tookMs ms", tookMs < 500)
        assertTrue(handoff.leaving)
        assertEquals("the release waits for the frame in flight", 1L, released.count)
        busy.release()
        assertTrue(released.await(5, TimeUnit.SECONDS))
        awaitIdle(handoff)
    }

    @Test
    fun theReleaseRunsOnTheRenderThreadBeforeLaterWork() {
        val busy = Busy(thread)
        val handoff = SurfaceHandoff(thread)
        val order = java.util.Collections.synchronizedList(ArrayList<String>())
        val names = ArrayList<String>()
        handoff.leave { order += "release"; names += Thread.currentThread().name }
        // A surface attached after the old one left: its work comes after the release.
        val done = CountDownLatch(1)
        thread.execute { order += "attach"; done.countDown() }
        busy.release()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("release", "attach"), order)
        assertTrue(names.single().startsWith("pool-"))
        awaitIdle(handoff)
    }

    @Test
    fun aFrameLostWithItsSurfaceIsKnownUntilTheReleaseHasRun() {
        val handoff = SurfaceHandoff(thread)
        assertFalse(handoff.leaving)
        val seenDuringFrame = AtomicInteger(-1)
        val frameStarted = CountDownLatch(1)
        val gate = CountDownLatch(1)
        thread.execute {
            frameStarted.countDown()
            gate.await(10, TimeUnit.SECONDS)
            // The frame fails on the vanishing surface and asks: is this the surface going away?
            seenDuringFrame.set(if (handoff.leaving) 1 else 0)
        }
        assertTrue(frameStarted.await(5, TimeUnit.SECONDS))
        handoff.leave { }
        gate.countDown()
        awaitIdle(handoff)
        assertEquals("the frame in flight saw the surface leaving", 1, seenDuringFrame.get())
        assertFalse(handoff.leaving)
    }

    @Test
    fun aFailingReleaseStillEndsTheLeaving() {
        val handoff = SurfaceHandoff(thread)
        val ran = CountDownLatch(1)
        handoff.leave { ran.countDown(); error("surface already gone") }
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        awaitIdle(handoff)
        assertFalse(handoff.leaving)
    }

    @Test
    fun severalSurfacesLeavingInARowAreAllCounted() {
        val busy = Busy(thread)
        val handoff = SurfaceHandoff(thread)
        val ran = AtomicInteger(0)
        repeat(3) { handoff.leave { ran.incrementAndGet() } }
        assertTrue(handoff.leaving)
        busy.release()
        awaitIdle(handoff)
        assertEquals(3, ran.get())
    }

    @Test
    fun aRefusedReleaseDoesNotLeaveTheStateStuck() {
        thread.shutdownNow()
        val handoff = SurfaceHandoff(thread)
        try {
            handoff.leave { }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
        assertFalse(handoff.leaving)
    }

    private fun awaitIdle(handoff: SurfaceHandoff) {
        val end = System.nanoTime() + 5_000_000_000L
        while (handoff.leaving && System.nanoTime() < end) Thread.sleep(5)
        assertFalse(handoff.leaving)
    }
}
