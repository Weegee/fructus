// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Test

class ChainPlanTest {
    /** A long stage (a to c, where c also reads a), then tone, then the pass of a late slider. */
    private val names = listOf("a", "b", "c", "tone", "vignette", "output")
    private val reads = listOf(listOf("source"), listOf("a"), listOf("b", "a"), listOf("c", "guide"), listOf("tone"), listOf("vignette"))

    private fun plan(cached: Set<String>, changed: Set<String>) =
        planChain(names, reads, setOf("output"), { names[it] in cached }, { names[it] in changed })

    private fun drawn(plan: ChainPlan) = names.filterIndexed { i, _ -> plan.draw[i] }

    @Test
    fun theFirstRenderDrawsEverythingAndHasNothingSteady() {
        val p = plan(cached = emptySet(), changed = names.toSet())
        assertEquals(names, drawn(p))
        assertEquals(emptySet<String>(), p.steady)
    }

    @Test
    fun aLateSliderKeepsWhatItsFirstPassReads() {
        val p = plan(cached = emptySet(), changed = setOf("vignette", "output"))
        assertEquals("nothing is kept yet, so all is drawn once more", names, drawn(p))
        assertEquals(setOf("tone"), p.steady)
    }

    @Test
    fun whatLiesBeforeAKeptResultIsNotDrawn() {
        val p = plan(cached = setOf("tone"), changed = setOf("vignette", "output"))
        assertEquals(listOf("vignette", "output"), drawn(p))
        assertEquals(setOf("tone"), p.reused)
        assertEquals(setOf("tone"), p.steady)
    }

    @Test
    fun aSliderInsideAStageKeepsEveryInputThatDoesNotChange() {
        val p = plan(cached = setOf("b"), changed = setOf("c", "tone", "vignette", "output"))
        assertEquals("a is read by c as well", listOf("a", "c", "tone", "vignette", "output"), drawn(p))
        assertEquals(setOf("b"), p.reused)
        assertEquals(setOf("a", "b"), p.steady)
    }

    /** After Noise Reduction moved, its passes fill the cache; the slider behind it must be able to push them out. */
    @Test
    fun aReusedResultMakesRoomAfterItsLastRead() {
        val p = plan(cached = setOf("a", "b"), changed = setOf("vignette", "output"))
        assertEquals(listOf("c", "tone", "vignette", "output"), drawn(p))
        assertEquals(setOf("a", "b"), p.reused)
        assertEquals("c is still to be read when it is drawn", listOf("b", "a"), p.spareAfter(2))
        assertEquals("tone is steady", listOf("c", "b", "a"), p.spareAfter(3))
    }

    @Test
    fun aPassNobodyReadsIsNotDrawn() {
        val p = planChain(listOf("x", "guide", "y"), listOf(listOf("source"), listOf("x"), listOf("guide")), setOf("guide"), { false }, { true })
        assertEquals(listOf(true, true, false), p.draw)
    }
}
