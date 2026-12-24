// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.History
import de.wg.fructus.shown
import de.wg.fructus.withFilterValues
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

    /** Auto, then a filter that computes light and colour: only the filter counts, and Auto comes back without it. */
    @Test
    fun aComputingFilterTakesThePlaceOfAuto() {
        val filterValues = mapOf("exposure" to 30, "contrast" to 12)
        controller.applyAuto(values)
        controller.step(Adjustment.EXPOSURE, 4) // by hand, on top of Auto's 18
        val auto = controller.live
        for (filter in listOf("athletic", "bright")) {
            controller.selectFilter(filter)
            assertEquals("the slider shows what lies on top", 4, controller.live.shown(Adjustment.EXPOSURE))
            assertEquals(0, controller.live.shown(Adjustment.TINT))
            val rendered = controller.live.withFilterValues(filterValues)
            assertEquals(34, rendered[Adjustment.EXPOSURE])
            assertEquals(12, rendered[Adjustment.CONTRAST])
            assertEquals("Auto's Tint is gone, not added", 0, rendered[Adjustment.TINT])
            controller.setFilterStrength(50)
            assertEquals(4 + 9 + 15, controller.live.withFilterValues(filterValues)[Adjustment.EXPOSURE])
            controller.setFilterStrength(0)
            assertEquals(22, controller.live.withFilterValues(filterValues)[Adjustment.EXPOSURE])
            assertEquals(22, controller.live.shown(Adjustment.EXPOSURE))
            controller.selectFilter(null)
            assertEquals(auto, controller.live)
        }
        controller.selectFilter("sunny")
        assertEquals("a look leaves Auto alone", 22, controller.live.shown(Adjustment.EXPOSURE))
    }

    @Test
    fun aSliderMovedUnderAComputingFilterStaysOnTop() {
        controller.applyAuto(values)
        controller.selectFilter("bright")
        controller.slide(Adjustment.EXPOSURE, 10)
        controller.slide(Adjustment.EXPOSURE, 7)
        controller.commitPending()
        assertEquals(7, controller.live.shown(Adjustment.EXPOSURE))
        assertEquals(37, controller.live.withFilterValues(mapOf("exposure" to 30))[Adjustment.EXPOSURE])
        controller.zero(Adjustment.EXPOSURE)
        assertEquals(0, controller.live.shown(Adjustment.EXPOSURE))
        controller.undo()
        controller.selectFilter(null)
        assertEquals(25, controller.live[Adjustment.EXPOSURE])
    }

    /** Auto would change nothing that shows, so it says why instead; at strength 0 the filter does nothing. */
    @Test
    fun autoUnderAComputingFilterOnlySaysWhy() {
        controller.selectFilter("athletic")
        val before = controller.history
        assertEquals(AutoOutcome(changed = false, set = 0, blockedBy = "athletic"), controller.applyAuto(values))
        assertEquals(before, controller.history)
        controller.setFilterStrength(0)
        assertTrue(controller.applyAuto(values).changed)
    }

    /** A drag through 0 ends as if it had gone straight there. */
    @Test
    fun aDragThroughZeroKeepsAutosPart() {
        controller.applyAuto(values)
        for (v in 17 downTo -5) controller.slide(Adjustment.EXPOSURE, v)
        controller.commitPending()
        assertEquals(-5, controller.live[Adjustment.EXPOSURE])
        assertEquals(18, controller.live.auto(Adjustment.EXPOSURE))
        for (v in -4..0) controller.slide(Adjustment.EXPOSURE, v)
        controller.commitPending()
        assertEquals("0 is no edit", 0, controller.live.auto(Adjustment.EXPOSURE))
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
