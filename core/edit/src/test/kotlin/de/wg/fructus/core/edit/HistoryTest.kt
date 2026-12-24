// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private fun state(i: Int): EditState =
        EditState.DEFAULT.with(Adjustment.entries[i % Adjustment.entries.size], (i % 199) - 99 or 1)

    /** T-UNDO-1: 100 steps back and forward again give the same state. */
    @Test
    fun hundredStepsBackAndForthGiveTheSameState() {
        var h = History()
        val states = mutableListOf<EditState>()
        var s = EditState.DEFAULT
        for (i in 1..100) {
            // exposure changes every step, so each commit is a real step
            s = s.with(Adjustment.EXPOSURE, i - 50)
                .with(Adjustment.entries[i % Adjustment.entries.size], (i * 37) % 201 - 100).withParts(Adjustment.TINT, 0, i % 7)
            h = h.commit(s)
            states += h.present
        }
        val end = h
        assertEquals(100, h.past.size)
        repeat(100) { h = h.undo() }
        assertEquals(EditState.DEFAULT, h.present)
        assertFalse(h.canUndo)
        for (i in 0 until 100) {
            h = h.redo()
            assertEquals(states[i], h.present)
        }
        assertEquals(end, h)
        assertFalse(h.canRedo)
    }

    @Test
    fun undoKeepsAtMostTheLimit() {
        var h = History()
        for (i in 1..150) h = h.commit(EditState.DEFAULT.with(Adjustment.EXPOSURE, i % 100 + 1).withParts(Adjustment.TINT, 0, i % 2))
        assertEquals(History.LIMIT, h.past.size)
    }

    /** One drag is one step: only the release commits, the values in between never reach the stack. */
    @Test
    fun oneCommitIsOneStep() {
        val h = History().commit(EditState.DEFAULT.with(Adjustment.CONTRAST, 40))
        assertEquals(1, h.past.size)
        assertEquals(EditState.DEFAULT, h.undo().present)
    }

    @Test
    fun committingThePresentChangesNothing() {
        val h = History().commit(state(3))
        assertSame(h, h.commit(state(3)))
    }

    @Test
    fun resetIsUndoable() {
        val edited = EditState.DEFAULT.withParts(Adjustment.WARMTH, -51, 20)
        val h = History().commit(edited).reset()
        assertTrue(h.present.isDefault)
        assertEquals(edited, h.undo().present)
    }

    @Test
    fun commitClearsRedo() {
        val h = History().commit(state(1)).commit(state(2)).undo().commit(state(5))
        assertFalse(h.canRedo)
    }
}
