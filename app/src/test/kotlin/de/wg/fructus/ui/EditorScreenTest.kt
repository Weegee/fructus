// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
    private lateinit var inputMode: InputModeManager
    private var autoOutcome by mutableStateOf<AutoOutcome?>(null)
    private var autoTaps = 0
    private var autoValues = mapOf(Adjustment.EXPOSURE to 18, Adjustment.HIGHLIGHTS to -22)

    @Before
    fun show() {
        val photo = samplePhoto().asImageBitmap()
        compose.setContent {
            inputMode = LocalInputModeManager.current
            FructusTheme(dark = false) {
                EditorScreen(
                    controller, photo, photo, onClose = {}, onDone = {},
                    onAuto = { autoTaps++; autoOutcome = controller.applyAuto(autoValues) },
                    autoOutcome = autoOutcome,
                    onAutoOutcomeShown = { autoOutcome = null },
                )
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

    /** A keyboard reaches Compare with Tab; Space and Enter each switch the original on, then off. */
    @OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun theKeyboardReachesAndTogglesCompare() {
        compose.runOnIdle { assertTrue(inputMode.requestInputMode(InputMode.Keyboard)) }
        compose.onNodeWithContentDescription("Close").performSemanticsAction(SemanticsActions.RequestFocus)
        val compare = compose.onNodeWithTag("compare")
        fun focused() = compare.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
        var tabs = 0
        while (!focused() && tabs++ < 12) {
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.Tab) }
            compose.waitForIdle()
        }
        compare.assertIsFocused()
        listOf(Key.Spacebar, Key.Enter, Key.NumPadEnter, Key.DirectionCenter).forEach { key ->
            compare.performKeyInput { keyDown(key) }
            compose.runOnIdle { assertFalse("$key acts before it is released", controller.comparing) }
            compare.performKeyInput { keyUp(key) }
            compose.onNodeWithTag("image").assertContentDescriptionEquals("Original")
            compare.performKeyInput { pressKey(key) }
            compose.onNodeWithTag("image").assertContentDescriptionEquals("Edited image")
        }
        compare.assertIsFocused()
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

    /** Auto leads the Adjust row with a spoken description; the Filter area does not offer it. */
    @Test
    fun autoSitsInTheAdjustRowOnly() {
        compose.onNodeWithTag("auto").assertContentDescriptionEquals("Set light and colour automatically")
        compose.onNodeWithText("Auto").assertExists()
        compose.runOnIdle { controller.selectArea(Area.FILTER) }
        compose.onNodeWithTag("auto").assertDoesNotExist()
    }

    /** A tap runs Auto once, says how many sliders it set and offers Undo, which takes it back in one step. */
    @Test
    fun autoTapShowsTheCountAndUndoTakesItBack() {
        compose.onNodeWithTag("auto").performClick()
        compose.waitForIdle()
        assertEquals(1, autoTaps)
        assertEquals(18, controller.live[Adjustment.EXPOSURE])
        compose.onNodeWithText("Auto set 2 sliders.").assertExists()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertTrue(controller.live.isDefault)
        compose.onNodeWithText("Auto set 2 sliders.").assertDoesNotExist()
    }

    /** When Auto has nothing to change, the message says so and offers no Undo. */
    @Test
    fun autoWithoutChangeSaysSo() {
        autoValues = emptyMap()
        compose.onNodeWithTag("auto").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Auto: nothing to change.").assertExists()
        compose.onNodeWithText("Undo").assertDoesNotExist()
    }

    /** Under a filter that computes light and colour Auto changes nothing and says what to do. */
    @Test
    fun autoUnderAComputingFilterSaysWhy() {
        compose.runOnIdle { controller.selectFilter("bright") }
        compose.onNodeWithTag("auto").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bright already sets light and colour.").assertExists()
        compose.onNodeWithTag("auto").assertContentDescriptionEquals("Bright already sets light and colour.")
        compose.onNodeWithText("Take off filter").performClick()
        compose.waitForIdle()
        assertEquals(null, controller.live.filter)
        compose.onNodeWithTag("auto").assertContentDescriptionEquals("Set light and colour automatically")
        compose.runOnIdle { controller.undo() }
        assertEquals("bright", controller.live.filter)
    }
}
