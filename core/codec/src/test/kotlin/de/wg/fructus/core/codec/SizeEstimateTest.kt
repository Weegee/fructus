// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SizeEstimateTest {
    @Test
    fun regionsStayInsideTheImageAndDoNotRepeat() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 8160 to 6120, 600 to 20000)) {
            val regions = SizeEstimate.sampleRegions(w, h)
            assertEquals(6, regions.size)
            assertEquals(regions.size, regions.toSet().size)
            for (r in regions) {
                assertTrue(r.left >= 0 && r.top >= 0 && r.left + r.width <= w && r.top + r.height <= h)
            }
        }
    }

    @Test
    fun smallImagesAreSampledWhole() {
        assertEquals(listOf(Region(0, 0, 800, 600)), SizeEstimate.sampleRegions(800, 600))
    }

    @Test
    fun estimateScalesPayloadByAreaAndKeepsOverhead() {
        val regions = List(4) { Region(0, 0, 100, 100) }
        // 1000 bytes payload per 10 000 px plus 500 bytes overhead each.
        val estimate = SizeEstimate.estimate(1000, 1000, regions, List(4) { 1500L }, overhead = 500)
        assertEquals(500 + 100_000L, estimate)
    }

    @Test
    fun searchFindsLowestQualityReachingTarget() {
        // Score rises by one point per quality step: 90 is reached at q = 80.
        val result = QualitySearch.lowestQuality(90.0, 50..100, maxAttempts = 6) { q -> 10.0 + q }
        assertTrue(result.reached)
        assertEquals(80, result.quality)
        assertTrue(result.attempts <= 6)
    }

    @Test
    fun searchStopsAfterFiveAttempts() {
        var calls = 0
        val result = QualitySearch.lowestQuality(90.0) { q -> calls++; q.toDouble() - 5 }
        assertEquals(5, calls)
        assertTrue(result.score >= 90.0)
        assertTrue(result.quality in 95..100)
    }

    @Test
    fun searchReportsUnreachedTarget() {
        val result = QualitySearch.lowestQuality(99.0, 1..100) { 50.0 }
        assertFalse(result.reached)
    }
}
