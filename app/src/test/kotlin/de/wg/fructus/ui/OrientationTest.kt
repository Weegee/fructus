// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import de.wg.fructus.core.edit.Crop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationTest {
    private fun of(c: Crop) = Orientation(c.quarterTurns, c.mirror)

    @Test
    fun theSameOrientationNeedsNoChange() {
        assertTrue(reorientation(Orientation(2, true), Orientation(2, true)).isIdentity)
    }

    @Test
    fun turnLeftIsAQuarterTurnTheOtherWay() {
        val before = Crop()
        val r = reorientation(of(before), of(before.rotatedLeft()))
        assertEquals(Reorientation(3, false), r)
        assertEquals(-90f, r.degrees, 0f)
    }

    @Test
    fun turnLeftStaysCounterClockwiseOnAMirroredPicture() {
        val before = Crop().mirrored()
        val r = reorientation(of(before), of(before.rotatedLeft()))
        assertEquals(-90f, r.degrees, 0f)
        assertEquals(false, r.mirror)
    }

    @Test
    fun mirrorIsAFlipWithoutATurn() {
        val before = Crop().rotatedLeft()
        assertEquals(Reorientation(0, true), reorientation(of(before), of(before.mirrored())))
    }

    @Test
    fun twoTurnsAreHalfAWholeTurn() {
        val before = Crop()
        val r = reorientation(of(before), of(before.rotatedLeft().rotatedLeft()))
        assertEquals(2, r.quarterTurns)
        assertEquals(180f, r.degrees, 0f)
    }
}
