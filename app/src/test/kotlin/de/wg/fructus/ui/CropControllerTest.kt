// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.AspectRatio
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.CropHandle
import de.wg.fructus.core.edit.ImageSize
import java.util.Locale
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The crop actions of the controller: one drag, turn, mirror or shape is one undo step. */
class CropControllerTest {
    private val upright = ImageSize(800, 600)

    private fun cropArea() = EditorController().also { it.selectArea(Area.CROP) }

    @Test
    fun oneHandleDragIsOneStepCommittedOnRelease() {
        val c = cropArea()
        repeat(10) { c.resizeCrop(CropHandle.BOTTOM_RIGHT, -it * 10.0, -it * 10.0, upright, 16.0) }
        assertEquals(0, c.history.past.size)
        assertTrue(c.cropDragging)
        assertTrue(c.live.crop.width < Crop.UNIT)
        c.commitPending()
        assertEquals(1, c.history.past.size)
        assertFalse(c.cropDragging)
        assertEquals(c.live.crop, c.history.present.crop)
    }

    @Test
    fun aDragWorksFromTheCropAtItsStartNotFromTheLastMove() {
        val c = cropArea()
        c.resizeCrop(CropHandle.RIGHT, -200.0, 0.0, upright, 16.0)
        c.resizeCrop(CropHandle.RIGHT, -100.0, 0.0, upright, 16.0)
        // 100 of 800 px are gone, not 300: the second delta replaces the first
        assertTrue(abs(c.live.crop.width - Crop.UNIT * 700 / 800) <= 2)
        c.commitPending()
        assertEquals(1, c.history.past.size)
    }

    @Test
    fun movingTheImageMovesTheCropTheOtherWay() {
        val c = cropArea()
        c.setAspect(AspectRatio.SQUARE, true, upright)
        val before = c.live.crop
        c.moveCrop(50.0, 0.0, upright)
        c.commitPending()
        assertTrue(c.history.present.crop.centerX < before.centerX)
        assertEquals(before.width, c.history.present.crop.width)
        assertEquals(2, c.history.past.size)
    }

    @Test
    fun theRulerIsOneStepAndTheValueResetIsAnother() {
        val c = cropArea()
        for (t in listOf(-5, -20, -35)) c.slideAngle(t, upright)
        assertEquals(0, c.history.past.size)
        c.commitPending()
        assertEquals(-35, c.history.present.crop.angleTenths)
        assertEquals(1, c.history.past.size)
        c.setAngle(0, upright)
        assertEquals(0, c.history.present.crop.angleTenths)
        assertEquals(2, c.history.past.size)
    }

    @Test
    fun aSingleActionSetsTheAngleInOneStep() {
        val c = cropArea()
        c.setAngle(25, upright)
        assertEquals(25, c.live.crop.angleTenths)
        assertEquals(1, c.history.past.size)
    }

    @Test
    fun turnAndMirrorAreOneStepEach() {
        val c = cropArea()
        c.rotateLeft()
        assertEquals(3, c.live.crop.quarterTurns)
        c.mirror()
        assertTrue(c.live.crop.mirror)
        assertEquals(2, c.history.past.size)
        c.undo()
        assertFalse(c.live.crop.mirror)
        c.undo()
        assertEquals(0, c.live.crop.quarterTurns)
    }

    @Test
    fun aShapeFitsTheFrameAndOrientationFollowsTheButton() {
        val c = cropArea()
        c.setAspect(AspectRatio.R4_3, null, upright)
        assertEquals(AspectRatio.R4_3, c.live.crop.aspect)
        assertEquals(4.0 / 3, c.live.crop.lockedRatio(upright)!!, 1e-9)
        c.setAspect(AspectRatio.R4_3, false, upright)
        assertEquals(3.0 / 4, c.live.crop.lockedRatio(upright)!!, 1e-9)
        assertFalse(c.live.crop.effectiveLandscape(upright))
        assertEquals(2, c.history.past.size)
    }

    @Test
    fun resetInTheCropAreaKeepsTheAdjustments() {
        val c = cropArea()
        c.slide(Adjustment.EXPOSURE, 30)
        c.commitPending()
        c.rotateLeft()
        assertTrue(c.canReset)
        c.reset()
        assertTrue(c.live.crop.isDefault)
        assertEquals(30, c.live[Adjustment.EXPOSURE])
        assertFalse(c.canReset)
        c.undo()
        assertEquals(3, c.live.crop.quarterTurns)
    }

    @Test
    fun resetElsewhereResetsEverything() {
        val c = EditorController()
        c.slide(Adjustment.EXPOSURE, 30)
        c.commitPending()
        c.selectArea(Area.CROP)
        c.rotateLeft()
        c.selectArea(Area.ADJUST)
        c.reset()
        assertTrue(c.live.isDefault)
    }

    @Test
    fun theAngleReadsWithTheLocalDecimalSeparatorAndARealMinus() {
        assertEquals("−3,5°", formatAngle(-35, Locale.GERMAN))
        assertEquals("−3.5°", formatAngle(-35, Locale.US))
        assertEquals("+12,0°", formatAngle(120, Locale.GERMAN))
        assertEquals("−45", formatRulerLabel(-45, Locale.GERMAN))
        assertEquals("0", formatRulerLabel(0, Locale.US))
        assertEquals("30", formatRulerLabel(30, Locale.GERMAN))
        assertEquals("0°", formatAngle(0, Locale.GERMAN))
    }
}
