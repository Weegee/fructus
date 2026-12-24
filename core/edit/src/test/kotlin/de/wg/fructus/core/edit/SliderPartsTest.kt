// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A slider value is what Auto set plus what the person moved by hand. */
class SliderPartsTest {
    private val tool = Adjustment.EXPOSURE
    private val auto = EditState.DEFAULT.withParts(tool, 0, 18)

    @Test
    fun aMoveByHandStaysApartFromAuto() {
        val moved = auto.with(tool, 25)
        assertEquals(25, moved[tool])
        assertEquals(18, moved.auto(tool))
        assertEquals(7, moved.hand(tool))
        assertSame(moved, moved.with(tool, 25))
        assertNotEquals(EditState.DEFAULT.with(tool, 25), moved)
    }

    @Test
    fun zeroClearsBothParts() {
        assertEquals(EditState.DEFAULT, auto.with(tool, 25).with(tool, 0))
        assertTrue(auto.with(tool, 0).isDefault)
        assertFalse(auto.isDefault)
    }

    @Test
    fun theSumHoldsTheRangeAndThePartsStay() {
        val s = EditState.DEFAULT.withParts(tool, 90, 40)
        assertEquals(100, s[tool])
        assertEquals(90, s.hand(tool))
        assertEquals(-100, auto.with(tool, -100)[tool])
        assertEquals(-118, auto.with(tool, -100).hand(tool))
        assertEquals(100, EditState.DEFAULT.withParts(tool, 500, 0).hand(tool))
    }

    /** Parts that cancel out leave the picture as it was: the export may copy the file. */
    @Test
    fun partsThatCancelOutAreNoEdit() {
        assertTrue(EditState.DEFAULT.withParts(tool, -18, 18).isDefault)
    }
}
