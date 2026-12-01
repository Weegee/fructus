// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SizeCapTest {
    /** A JPEG-like size curve: ln(size) grows linearly with quality. */
    private fun curve(at97: Long, perStep: Double = 0.05): (Int) -> Long = { q -> (at97 * exp(-(97 - q) * perStep)).toLong() }

    private fun run(limit: Long, size: (Int) -> Long, start: Int = 97): Pair<SizeCap.Fit<Int>, List<Int>> {
        val tried = mutableListOf<Int>()
        val fit = SizeCap.fit(limit, start, size(start), { q -> tried += q; q }, { q -> size(q) })
        return fit to tried
    }

    @Test
    fun findsTheHighestQualityThatFits() {
        val size = curve(4_200_000)
        val (fit, tried) = run(3_800_000, size)
        assertTrue(fit.withinLimit)
        assertTrue(size(fit.best.quality) <= 3_800_000)
        // One quality step higher would not fit.
        assertTrue(size(fit.best.quality + 1) > 3_800_000)
        assertTrue("took ${tried.size} encodes", tried.size <= 5)
    }

    @Test
    fun largeGapStaysWithinTheAttemptBudget() {
        val size = curve(12_000_000)
        val (fit, tried) = run(1_500_000, size)
        assertTrue(fit.withinLimit)
        assertTrue(size(fit.best.quality) <= 1_500_000)
        assertTrue(tried.size <= SizeCap.MAX_ATTEMPTS)
        assertTrue(fit.belowFloor)
    }

    @Test
    fun smallOvershootStaysAboveTheFloor() {
        val (fit, _) = run(4_100_000, curve(4_200_000))
        assertFalse(fit.belowFloor)
        assertTrue(fit.best.quality > 90)
    }

    @Test
    fun neverReturnsAFileLargerThanTheLimitWhenAnyQualityFits() {
        for (limit in listOf(300_000L, 1_000_000L, 3_000_000L, 4_199_999L)) {
            for (step in listOf(0.02, 0.05, 0.09)) {
                val size = curve(4_200_000, step)
                if (size(1) > limit) continue
                val (fit, _) = run(limit, size)
                assertTrue("limit $limit step $step", fit.withinLimit && size(fit.best.quality) <= limit)
            }
        }
    }

    @Test
    fun saysSoWhenNothingFits() {
        // Even quality 1 is larger than the limit: the smallest file is returned and flagged.
        val (fit, tried) = run(10, curve(4_200_000))
        assertFalse(fit.withinLimit)
        assertEquals(1, fit.best.quality)
        assertTrue(tried.size <= SizeCap.MAX_ATTEMPTS)
    }

    @Test
    fun worksForWebpStartingAtOneHundred() {
        val size = curve(900_000, 0.03)
        val tried = mutableListOf<Int>()
        val fit = SizeCap.fit(500_000, 100, 910_000, { q -> tried += q; q }, { q -> size(q + 3) })
        assertTrue(fit.withinLimit)
        assertTrue(tried.all { it in 1..99 })
    }
}
