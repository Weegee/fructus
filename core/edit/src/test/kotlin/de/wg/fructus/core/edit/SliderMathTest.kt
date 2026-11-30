// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Test

/** T-UI-4 on the logic level; the Compose test in app checks the buttons. */
class SliderMathTest {
    @Test
    fun buttonsReachEveryWholeValue() {
        for (tool in Adjustment.entries) {
            var v = tool.min
            val seen = mutableListOf(v)
            while (v < tool.max) {
                val next = SliderMath.step(tool, v, 1)
                assertEquals(v + 1, next)
                v = next
                seen += v
            }
            assertEquals(tool.range.toList(), seen)
            assertEquals(tool.max, SliderMath.step(tool, tool.max, 1))
            assertEquals(tool.min, SliderMath.step(tool, tool.min, -1))
        }
    }

    @Test
    fun dragSnapsToZeroNearZero() {
        val t = Adjustment.EXPOSURE
        assertEquals(0, SliderMath.fromFraction(t, 0.5f))
        assertEquals(0, SliderMath.fromFraction(t, SliderMath.toFraction(t, 2)))
        assertEquals(0, SliderMath.fromFraction(t, SliderMath.toFraction(t, -2)))
        assertEquals(3, SliderMath.fromFraction(t, SliderMath.toFraction(t, 3)))
    }

    @Test
    fun dragReachesEveryValueOutsideTheSnap() {
        for (tool in listOf(Adjustment.EXPOSURE, Adjustment.SHARPNESS)) {
            for (v in tool.range) {
                val expected = if (kotlin.math.abs(v) <= SliderMath.SNAP) 0 else v
                assertEquals(expected, SliderMath.fromFraction(tool, SliderMath.toFraction(tool, v)))
            }
        }
    }

    @Test
    fun dragIsClampedToTheEnds() {
        assertEquals(-100, SliderMath.fromFraction(Adjustment.VIGNETTE, -0.3f))
        assertEquals(100, SliderMath.fromFraction(Adjustment.NOISE, 1.4f))
    }
}
