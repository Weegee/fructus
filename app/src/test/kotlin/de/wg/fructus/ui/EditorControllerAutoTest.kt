// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.History
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auto in the editor logic: absolute values, one undo step, nothing else touched. */
class EditorControllerAutoTest {
    private val commits = mutableListOf<History>()
    private val controller = EditorController(onCommit = { commits += it })
    private val values = mapOf(Adjustment.EXPOSURE to 18, Adjustment.BLACK_POINT to 4, Adjustment.VIBRANCE to 0, Adjustment.TINT to -6)

    @Test
    fun autoIsOneUndoStep() {
        controller.step(Adjustment.CONTRAST, 1)
        val before = controller.live
        val past = controller.history.past.size
        val outcome = controller.applyAuto(values)
        assertEquals(AutoOutcome(changed = true, set = 3), outcome)
        assertEquals(past + 1, controller.history.past.size)
        assertEquals(18, controller.live[Adjustment.EXPOSURE])
        assertEquals(-6, controller.live[Adjustment.TINT])
        controller.undo()
        assertEquals(before, controller.live)
    }

    @Test
    fun theSameValuesAgainAddNoStep() {
        controller.applyAuto(values)
        val past = controller.history.past.size
        val commitsBefore = commits.size
        val again = controller.applyAuto(values)
        assertFalse(again.changed)
        assertEquals(3, again.set)
        assertEquals(past, controller.history.past.size)
        assertEquals(commitsBefore, commits.size)
    }

    @Test
    fun otherSlidersAndTheFilterStay() {
        controller.slide(Adjustment.VIGNETTE, 20)
        controller.commitPending()
        controller.selectFilter("sunny")
        controller.applyAuto(values)
        assertEquals(20, controller.live[Adjustment.VIGNETTE])
        assertEquals("sunny", controller.live.filter)
    }

    @Test
    fun aRunningDragIsCommittedFirst() {
        controller.slide(Adjustment.SHADOWS, 31)
        val past = controller.history.past.size
        controller.applyAuto(values)
        assertEquals(past + 2, controller.history.past.size)
        assertEquals(31, controller.live[Adjustment.SHADOWS])
        controller.undo()
        assertEquals(31, controller.live[Adjustment.SHADOWS])
        assertEquals(0, controller.live[Adjustment.EXPOSURE])
        assertTrue(controller.history.canUndo)
    }
}
