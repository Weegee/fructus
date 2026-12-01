// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.semantics.SemanticsActions
import de.wg.fructus.core.edit.Adjustment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w448dp-h998dp-xhdpi")
class EditorScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val controller = EditorController()

    @Before
    fun show() {
        val photo = samplePhoto().asImageBitmap()
        compose.setContent {
            FructusTheme(dark = false) {
                EditorScreen(controller, photo, photo, onClose = {}, onDone = {})
            }
        }
    }

    /** T-UI-4: − and + change by exactly 1, a tap on the number sets 0, each tap is one step. */
    @Test
    fun buttonsStepByOneAndTheNumberResets() {
        repeat(3) { compose.onNodeWithTag("more").performClick() }
        assertEquals(3, controller.live[Adjustment.EXPOSURE])
        repeat(5) { compose.onNodeWithTag("less").performClick() }
        assertEquals(-2, controller.live[Adjustment.EXPOSURE])
        compose.onNodeWithTag("value").assertContentDescriptionEquals("\u22122, tap to set to 0")
        compose.onNodeWithTag("value").performClick()
        assertEquals(0, controller.live[Adjustment.EXPOSURE])
        assertEquals(9, controller.history.past.size)
    }

    /** One drag is one undo step, however far the finger moved. */
    @Test
    fun oneDragIsOneStep() {
        compose.onNodeWithTag("slider").performTouchInput { swipeRight(startX = centerX, endX = right - 4f) }
        compose.waitForIdle()
        val v = controller.live[Adjustment.EXPOSURE]
        assertTrue("drag moved the value to $v", v > 50)
        assertEquals(1, controller.history.past.size)
        assertEquals(v, controller.history.present[Adjustment.EXPOSURE])
    }

    /** T-CMP-1: holding Compare shows the original at the same zoom and place; releasing shows the edit. */
    @Test
    fun holdingCompareShowsTheOriginalAtTheSameZoom() {
        compose.onNodeWithTag("more").performClick()
        fun zoom() = compose.onNodeWithTag("image").fetchSemanticsNode().config[ImageZoom]
        val unzoomed = zoom()
        compose.onNodeWithTag("image").performTouchInput { doubleClick() }
        compose.waitForIdle()
        val zoomed = zoom()
        assertTrue("double tap zooms: $unzoomed -> $zoomed", zoomed.startsWith("2.5@"))
        compose.onNodeWithTag("compare").performTouchInput { down(center) }
        compose.onNodeWithTag("image").assertContentDescriptionEquals("Original")
        assertEquals(zoomed, zoom())
        assertTrue(controller.comparing)
        compose.onNodeWithTag("compare").performTouchInput { up() }
        compose.onNodeWithTag("image").assertContentDescriptionEquals("Edited image")
        assertEquals(zoomed, zoom())
        assertFalse(controller.comparing)
    }

    /** T-UI-6 in part: Compare works without holding, through the accessibility click. */
    @Test
    fun accessibilityClickTogglesCompare() {
        compose.onNodeWithTag("compare").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("image").assertContentDescriptionEquals("Original")
        compose.onNodeWithTag("compare").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("image").assertContentDescriptionEquals("Edited image")
    }

    @Test
    fun undoRedoAndResetFromTheActionRow() {
        compose.onNodeWithTag("more").performClick()
        compose.onNodeWithText("Reset").performClick()
        assertTrue(controller.live.isDefault)
        compose.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf("Undo"))).performClick()
        assertEquals(1, controller.live[Adjustment.EXPOSURE])
        compose.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf("Redo"))).performClick()
        assertTrue(controller.live.isDefault)
    }

    @Test
    fun choosingAToolShowsItsSlider() {
        compose.onNodeWithText("Contrast").performClick()
        compose.onNodeWithTag("more").performClick()
        assertEquals(1, controller.live[Adjustment.CONTRAST])
        assertEquals(0, controller.live[Adjustment.EXPOSURE])
    }

    /** Auto never changed the picture, so the Adjust row no longer offers it. */
    @Test
    fun theAdjustRowOffersNoAutoSwitch() {
        compose.onNodeWithText("Auto").assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("Exposure").fetchSemanticsNodes().isNotEmpty())
    }
}
