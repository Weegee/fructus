// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import org.junit.Assert.assertEquals
import org.junit.Test

class OrientationTest {
    private val w = 4
    private val h = 2

    @Test
    fun uprightSizeSwapsForFiveToEight() {
        for (o in 1..4) assertEquals(w to h, Orientation.uprightSize(o, w, h))
        for (o in 5..8) assertEquals(h to w, Orientation.uprightSize(o, w, h))
    }

    @Test
    fun cornersMapToDistinctStoredCorners() {
        val storedCorners = setOf(0 to 0, (w - 1) to 0, 0 to (h - 1), (w - 1) to (h - 1))
        for (o in 1..8) {
            val (uw, uh) = Orientation.uprightSize(o, w, h)
            val mapped = listOf(0 to 0, (uw - 1) to 0, 0 to (uh - 1), (uw - 1) to (uh - 1))
                .map { (x, y) -> Orientation.storedPoint(o, w, h, x, y) }
                .toSet()
            assertEquals("orientation $o", storedCorners, mapped)
        }
    }

    @Test
    fun orientationSixTopLeftIsStoredBottomLeft() {
        assertEquals(0 to (h - 1), Orientation.storedPoint(6, w, h, 0, 0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun orientationZeroThrows() {
        Orientation.storedPoint(0, w, h, 0, 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun orientationNineThrows() {
        Orientation.storedPoint(9, w, h, 0, 0)
    }
}
