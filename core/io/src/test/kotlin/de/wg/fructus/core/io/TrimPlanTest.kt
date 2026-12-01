// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrimPlanTest {
    @Test
    fun noActionBelowRunningLow() {
        assertTrue(TrimPlan.actionsFor(TrimPlan.RUNNING_MODERATE).isEmpty())
    }

    @Test
    fun runningCriticalDropsCachesAndShrinksThePreview() {
        assertEquals(setOf(TrimAction.DROP_CACHES, TrimAction.SHRINK_PREVIEW), TrimPlan.actionsFor(TrimPlan.RUNNING_CRITICAL))
    }

    @Test
    fun hiddenUiSavesTheDraftAndReleasesGl() {
        val actions = TrimPlan.actionsFor(TrimPlan.UI_HIDDEN)
        assertTrue(TrimAction.SAVE_DRAFT in actions && TrimAction.RELEASE_GL in actions)
        assertTrue(TrimAction.RELEASE_IMAGES !in actions)
    }

    @Test
    fun backgroundLevelsReleaseThePhoto() {
        for (level in listOf(TrimPlan.BACKGROUND, TrimPlan.MODERATE, TrimPlan.COMPLETE)) {
            val actions = TrimPlan.actionsFor(level)
            assertTrue("level $level", TrimAction.RELEASE_IMAGES in actions && TrimAction.SAVE_DRAFT in actions)
            // A hidden app has no preview to shrink.
            assertTrue(TrimAction.SHRINK_PREVIEW !in actions)
        }
    }

    @Test
    fun theDraftIsAlwaysSavedBeforeAnythingIsReleased() {
        for (level in 0..100) {
            val a = TrimPlan.actionsFor(level)
            if (TrimAction.RELEASE_IMAGES in a || TrimAction.RELEASE_GL in a) assertTrue("level $level", TrimAction.SAVE_DRAFT in a)
        }
    }
}
