// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The key logic of the live preview cache: what makes two renders share a texture and what does not. */
class PassKeysTest {
    private val keys = mapOf("source" to 11L, "linearize" to 22L)

    private fun seed(
        name: String = "exposure", program: Int = 3, w: Int = 100, h: Int = 80,
        reads: Map<String, String> = mapOf("u_src" to "linearize"), known: Map<String, Long> = keys,
    ) = passSeed(name, program, w, h, reads, known)?.value

    @Test
    fun aPassWithTheSameInputsGetsTheSameSeed() {
        assertEquals(seed(), seed())
    }

    @Test
    fun theSeedFollowsNameProgramSizeAndInputKeys() {
        val base = seed()
        assertNotEquals(base, seed(name = "tone"))
        assertNotEquals(base, seed(program = 4))
        assertNotEquals(base, seed(w = 101))
        assertNotEquals(base, seed(h = 81))
        assertNotEquals(base, seed(known = keys + ("linearize" to 23L)))
        assertNotEquals(base, seed(reads = mapOf("u_src" to "source")))
        assertNotEquals(base, seed(reads = mapOf("u_other" to "linearize")))
    }

    @Test
    fun theOrderOfTheSamplersCounts() {
        val a = seed(reads = linkedMapOf("u_src" to "source", "u_ab" to "linearize"))
        val b = seed(reads = linkedMapOf("u_ab" to "linearize", "u_src" to "source"))
        assertNotEquals(a, b)
    }

    @Test
    fun aPassWhoseInputHasNoKeyHasNoSeed() {
        assertNull(seed(known = emptyMap()))
        assertNull(seed(reads = mapOf("u_src" to "linearize", "u_ab" to "guide")))
        assertNotNull(seed(reads = emptyMap()))
    }

    @Test
    fun theRegionKeyNamesThePixelsAndTheRectangle() {
        val r = PixelRect(0, 0, 1024, 1024)
        val base = regionKey(5L, r)
        assertEquals(base, regionKey(5L, PixelRect(0, 0, 1024, 1024)))
        assertNotEquals(base, regionKey(6L, r))
        assertNotEquals(base, regionKey(5L, PixelRect(1, 0, 1024, 1024)))
        assertNotEquals(base, regionKey(5L, PixelRect(0, 1, 1024, 1024)))
        assertNotEquals(base, regionKey(5L, PixelRect(0, 0, 1023, 1024)))
        assertNotEquals(base, regionKey(5L, PixelRect(0, 0, 1024, 1023)))
    }

    @Test
    fun theAccumulatorKeyFollowsPixelsSizeAndTheChunkPassUniforms() {
        val passes = listOf("linearize" to 1L, "exposure" to 2L)
        val base = accumulatorKey(5L, 512, 384, 1024, passes)
        assertEquals(base, accumulatorKey(5L, 512, 384, 1024, listOf("linearize" to 1L, "exposure" to 2L)))
        assertNotEquals(base, accumulatorKey(6L, 512, 384, 1024, passes))
        assertNotEquals(base, accumulatorKey(5L, 511, 384, 1024, passes))
        assertNotEquals(base, accumulatorKey(5L, 512, 383, 1024, passes))
        assertNotEquals(base, accumulatorKey(5L, 512, 384, 512, passes))
        // An Exposure step changes the uniform key of the exposure pass only, and that is enough.
        assertNotEquals(base, accumulatorKey(5L, 512, 384, 1024, listOf("linearize" to 1L, "exposure" to 3L)))
    }

    @Test
    fun everyChunkHasItsOwnName() {
        assertNotEquals(chunkName(0, 1024), chunkName(1024, 0))
        assertEquals(chunkName(1024, 0), chunkName(1024, 0))
    }

    // -- reuseOrDraw: the order of hit, take, draw and offer ----

    private class Fake(budget: Long = 1000) {
        val cache = PassCache(budget)
        val freed = ArrayList<Int>()
        var drawn = 0
        var reused = 0
        private var next = 100

        fun get(name: String, key: Long, bytes: Long = 100, force: Boolean = false) =
            cache.reuseOrDraw(name, key, force, free = { freed += it }, bytesOf = { bytes }, onReuse = { reused++ }) {
                drawn++
                next++
            }
    }

    @Test
    fun theSameKeyIsDrawnOnceAndThenReused() {
        val f = Fake()
        val first = f.get("tone", 7)
        assertEquals(first, f.get("tone", 7))
        assertEquals(first, f.get("tone", 7))
        assertEquals(1, f.drawn)
        assertEquals(2, f.reused)
        assertTrue(f.freed.isEmpty())
        assertTrue(f.cache.owns(first))
    }

    @Test
    fun aNewKeyFreesTheStaleTextureAndKeepsTheNewOne() {
        val f = Fake()
        val old = f.get("tone", 7)
        val new = f.get("tone", 8)
        assertNotEquals(old, new)
        assertEquals(listOf(old), f.freed)
        assertFalse(f.cache.owns(old))
        assertTrue(f.cache.owns(new))
        assertEquals(100L, f.cache.usedBytes)
        assertEquals(2, f.drawn)
    }

    @Test
    fun aRefusedTextureStaysWithTheCaller() {
        val f = Fake(budget = 150)
        val a = f.get("exposure", 1)
        val b = f.get("tone", 2)
        assertTrue(f.cache.owns(a))
        assertFalse(f.cache.owns(b))
        assertTrue("the caller frees what the cache refused, so the cache must not have freed it", b !in f.freed)
        // The refused pass is drawn again on the next render: it has no entry.
        f.get("tone", 2)
        assertEquals(3, f.drawn)
    }

    @Test
    fun aForcedEntryStaysBeyondTheBudgetAndIsReused() {
        val f = Fake(budget = 50)
        val source = f.get("source", 1, bytes = 400, force = true)
        assertTrue(f.cache.owns(source))
        assertEquals(source, f.get("source", 1, bytes = 400, force = true))
        assertEquals(1, f.drawn)
        assertEquals(400L, f.cache.usedBytes)
    }

    @Test
    fun aStageSwitchedOffIsDroppedWithItsChunks() {
        val f = Fake()
        val names = listOf("an:acc", chunkName(0, 0), chunkName(1024, 0))
        names.forEachIndexed { i, n -> f.get(n, i.toLong(), force = true) }
        val gone = f.cache.retainOnly(setOf("an:acc"))
        assertEquals(2, gone.size)
        assertEquals(100L, f.cache.usedBytes)
    }
}
