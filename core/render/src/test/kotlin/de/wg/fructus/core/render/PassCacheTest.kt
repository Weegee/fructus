// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PassCacheTest {
    private fun entry(key: Long, texture: Int, bytes: Long = 100) = PassCache.Entry(key, texture, bytes)

    @Test
    fun anEntryHitsOnlyWithTheSameKey() {
        val cache = PassCache(1000)
        val e = entry(7, 1)
        assertTrue(cache.offer("tone", e))
        assertSame(e, cache.hit("tone", 7))
        assertNull(cache.hit("tone", 8))
        assertNull(cache.hit("exposure", 7))
    }

    @Test
    fun peekFindsAnEntryWhateverItWasMadeFrom() {
        val cache = PassCache(1000)
        val e = entry(7, 1)
        cache.offer("guide_local", e)
        assertSame(e, cache.peek("guide_local"))
        assertNull(cache.peek("guide_definition"))
        cache.take("guide_local")
        assertNull(cache.peek("guide_local"))
    }

    @Test
    fun theBudgetKeepsTheFirstPassesAndRefusesTheLaterOnes() {
        val cache = PassCache(250)
        assertTrue(cache.offer("linearize", entry(1, 1)))
        assertTrue(cache.offer("exposure", entry(2, 2)))
        assertFalse(cache.offer("tone", entry(3, 3)))
        assertFalse(cache.owns(3))
        assertEquals(200, cache.usedBytes)
    }

    @Test
    fun aForcedEntryExceedsTheBudget() {
        val cache = PassCache(50)
        assertTrue(cache.offer("source", entry(1, 1, 400), force = true))
        assertTrue(cache.owns(1))
    }

    @Test
    fun takingAnEntryFreesItsBudgetAndOwnership() {
        val cache = PassCache(1000)
        cache.offer("tone", entry(3, 5))
        val taken = cache.take("tone")
        assertEquals(5, taken?.texture)
        assertFalse(cache.owns(5))
        assertEquals(0, cache.usedBytes)
        assertTrue(cache.offer("tone", entry(4, 6)))
    }

    @Test
    fun makeRoomTakesTheCandidatesInOrderAndOnlyAsManyAsNeeded() {
        val cache = PassCache(300)
        cache.offer("noise_final", entry(1, 1))
        cache.offer("tone", entry(2, 2))
        cache.offer("geometry", entry(3, 3))
        assertEquals(listOf(3), cache.makeRoom(100, listOf("vignette", "geometry", "tone", "noise_final")).map { it.texture })
        assertEquals(200, cache.usedBytes)
        assertTrue(cache.makeRoom(100, listOf("tone")).isEmpty()) // it fits already
        assertTrue(cache.makeRoom(400, listOf("tone", "noise_final")).isEmpty()) // it never will: nothing is lost for it
        assertTrue(cache.owns(1) && cache.owns(2))
    }

    @Test
    fun retainOnlyDropsThePassesOfAStageThatWasSwitchedOff() {
        val cache = PassCache(1000)
        cache.offer("exposure", entry(1, 1))
        cache.offer("noise_prep", entry(2, 2))
        cache.offer("tone", entry(3, 3))
        val gone = cache.retainOnly(setOf("exposure", "tone"))
        assertEquals(listOf(2), gone.map { it.texture })
        assertFalse(cache.owns(2))
        assertTrue(cache.owns(1) && cache.owns(3))
    }

    @Test
    fun clearHandsEverythingBack() {
        val cache = PassCache(1000)
        cache.offer("a", entry(1, 1))
        cache.offer("b", entry(2, 2))
        assertEquals(setOf(1, 2), cache.clear().map { it.texture }.toSet())
        assertEquals(0, cache.usedBytes)
    }

    @Test
    fun theKeyDependsOnEveryValueAndTheirOrder() {
        fun key(vararg v: Float) = KeyHash().also { h -> v.forEach { h.mix(it) } }.value
        assertEquals(key(1f, 2f), key(1f, 2f))
        assertNotEquals(key(1f, 2f), key(2f, 1f))
        assertNotEquals(key(1f, 2f), key(1f, 2.0000002f))
        assertNotEquals(KeyHash().mix("u_ev").mix(1f).value, KeyHash().mix("u_contrast").mix(1f).value)
        assertNotEquals(KeyHash().mix(floatArrayOf(1f, 2f)).value, KeyHash().mix(floatArrayOf(1f, 2f, 0f)).value)
    }
}
