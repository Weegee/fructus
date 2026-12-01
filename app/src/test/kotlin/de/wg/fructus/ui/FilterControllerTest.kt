// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.History
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.FilterKeys
import de.wg.fructus.core.render.FilterParams
import de.wg.fructus.toRenderParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterControllerTest {
    private val commits = mutableListOf<History>()
    private val controller = EditorController(onCommit = { commits += it })

    @Test
    fun choosingAFilterIsOneStepAndAnEdit() {
        assertFalse(controller.hasChanges)
        controller.selectFilter("sunny")
        assertEquals("sunny", controller.live.filter)
        assertEquals(100, controller.live.filterStrength)
        assertTrue(controller.hasChanges)
        assertEquals(1, commits.size)
        assertTrue(controller.history.canUndo)
    }

    @Test
    fun choosingTheSameFilterAgainChangesNothing() {
        controller.selectFilter("sunny")
        controller.selectFilter("sunny")
        assertEquals(1, commits.size)
    }

    @Test
    fun aStrengthDragIsOneStepOnRelease() {
        controller.selectFilter("sunny")
        for (v in listOf(90, 70, 40)) controller.slideFilterStrength(v)
        assertEquals(40, controller.live.filterStrength)
        assertEquals(100, controller.history.present.filterStrength)
        assertEquals(1, commits.size)
        controller.commitPending()
        assertEquals(2, commits.size)
        assertEquals(40, controller.history.present.filterStrength)
        controller.undo()
        assertEquals(100, controller.live.filterStrength)
        assertEquals("sunny", controller.live.filter)
    }

    @Test
    fun switchingKeepsTheStrength() {
        controller.selectFilter("sunny")
        controller.slideFilterStrength(55)
        controller.selectFilter("moody") // commits the pending drag, then switches
        assertEquals("moody", controller.live.filter)
        assertEquals(55, controller.live.filterStrength)
        assertEquals(2, commits.size)
    }

    @Test
    fun aStrengthWithoutAFilterIsIgnored() {
        controller.slideFilterStrength(20)
        controller.commitPending()
        assertTrue(commits.isEmpty())
    }

    @Test
    fun resetInTheFilterAreaRemovesOnlyTheFilter() {
        controller.slide(Adjustment.EXPOSURE, 30)
        controller.selectFilter("sunny")
        controller.selectArea(Area.FILTER)
        assertTrue(controller.canReset)
        controller.reset()
        assertNull(controller.live.filter)
        assertEquals(30, controller.live[Adjustment.EXPOSURE])
        assertFalse(controller.canReset)
        controller.undo()
        assertEquals("sunny", controller.live.filter)
    }

    @Test
    fun resetElsewhereTreatsAFilterAsAnEdit() {
        controller.selectFilter("sunny")
        controller.selectArea(Area.ADJUST)
        assertTrue(controller.canReset)
        controller.reset()
        assertTrue(controller.live.isDefault)
    }

    @Test
    fun setStrengthByActionIsOneStepAndNoneClearsIt() {
        controller.selectFilter("sunny")
        controller.setFilterStrength(0)
        assertEquals(0, controller.live.filterStrength)
        assertTrue(controller.hasChanges)
        controller.selectFilter(null)
        assertTrue(controller.live.isDefault)
    }

    @Test
    fun theRenderParametersFollowTheFilter() {
        val size = ImageSize(400, 300)
        assertEquals(FilterParams(), EditState.DEFAULT.toRenderParams(size).filter)
        val state = EditState.DEFAULT.withFilter(FilterKeys.ALL.last(), 35)
        assertEquals(FilterParams(FilterKeys.ALL.last(), 35), state.toRenderParams(size).filter)
        // a key from a newer build renders nothing
        assertEquals(FilterParams(), EditState.DEFAULT.withFilter("from-the-future", 80).toRenderParams(size).filter)
        // Compare shows the original: default state, so no filter
        assertEquals(FilterParams(), EditState().toRenderParams(size).filter)
    }
}
