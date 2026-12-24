// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterStateTest {
    @Test
    fun noFilterIsTheDefault() {
        assertNull(EditState.DEFAULT.filter)
        assertEquals(100, EditState.DEFAULT.filterStrength)
        assertTrue(EditState.DEFAULT.isDefault)
    }

    @Test
    fun theFirstChoiceStartsAtFullStrength() {
        val s = EditState.DEFAULT.withFilter("bold")
        assertEquals("bold", s.filter)
        assertEquals(100, s.filterStrength)
        assertFalse(s.isDefault)
    }

    @Test
    fun switchingKeepsTheStrengthAndClearingForgetsIt() {
        val s = EditState.DEFAULT.withFilter("bold").withFilterStrength(40).withFilter("airy")
        assertEquals("airy", s.filter)
        assertEquals(40, s.filterStrength)
        val cleared = s.withFilter(null)
        assertNull(cleared.filter)
        assertEquals(100, cleared.filterStrength)
        assertEquals(EditState.DEFAULT, cleared)
        assertEquals(100, cleared.withFilter("matte").filterStrength)
    }

    @Test
    fun strengthIsClampedAndNeedsAFilter() {
        val s = EditState.DEFAULT.withFilter("bold")
        assertEquals(100, s.withFilterStrength(250).filterStrength)
        assertEquals(0, s.withFilterStrength(-5).filterStrength)
        assertSame(EditState.DEFAULT, EditState.DEFAULT.withFilterStrength(30))
        assertEquals(100, EditState.DEFAULT.withFilter("bold", 900).filterStrength)
    }

    @Test
    fun strengthZeroStillCountsAsAnEdit() {
        val s = EditState.DEFAULT.withFilter("bold", 0)
        assertEquals(0, s.filterStrength)
        assertFalse(s.isDefault)
    }

    @Test
    fun anEmptyKeyIsNoFilter() {
        assertEquals(EditState.DEFAULT, EditState.DEFAULT.withFilter(""))
    }

    @Test
    fun unchangedChoiceKeepsTheObject() {
        val s = EditState.DEFAULT.withFilter("bold", 70)
        assertSame(s, s.withFilter("bold"))
        assertSame(s, s.withFilterStrength(70))
    }

    @Test
    fun equalsHashCodeAndToStringSeeTheFilter() {
        val a = EditState.DEFAULT.withFilter("bold", 60)
        assertEquals(a, EditState.DEFAULT.withFilter("bold", 60))
        assertEquals(a.hashCode(), EditState.DEFAULT.withFilter("bold", 60).hashCode())
        assertNotEquals(a, EditState.DEFAULT.withFilter("bold", 61))
        assertNotEquals(a, EditState.DEFAULT.withFilter("airy", 60))
        assertNotEquals(a, EditState.DEFAULT)
        assertTrue(a.toString().contains("filter=bold@60"))
        assertFalse(EditState.DEFAULT.toString().contains("filter"))
    }

    @Test
    fun otherEditsKeepTheFilter() {
        val s = EditState.DEFAULT.withFilter("retro", 33).with(Adjustment.EXPOSURE, 10).withParts(Adjustment.TINT, 0, 4)
        assertEquals("retro", s.filter)
        assertEquals(33, s.filterStrength)
    }

    @Test
    fun undoAndRedoStepOverFilterChoicesAndDrags() {
        var h = History().commit(EditState.DEFAULT.withFilter("bold"))
        h = h.commit(h.present.withFilterStrength(30)) // one drag, one step
        assertEquals(2, h.past.size)
        h = h.undo()
        assertEquals(100, h.present.filterStrength)
        assertEquals("bold", h.present.filter)
        h = h.undo()
        assertNull(h.present.filter)
        h = h.redo().redo()
        assertEquals(30, h.present.filterStrength)
        assertEquals(EditState.DEFAULT, h.reset().present)
        assertTrue(h.reset().canUndo)
    }
}
