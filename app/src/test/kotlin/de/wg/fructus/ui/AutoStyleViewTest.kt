// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.wg.fructus.core.edit.Adjustment
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The two ways to the Auto style: the menu on a long press of Auto and the settings page behind the gear. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w448dp-h998dp-xhdpi")
class AutoStyleViewTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val controller = EditorController()
    private var style by mutableStateOf(AutoStyle.RICH)
    private var settingsOpen by mutableStateOf(false)
    private var taps = 0
    private val applied = ArrayList<AutoStyle>()

    @Before
    fun show() {
        val photo = samplePhoto().asImageBitmap()
        compose.setContent {
            FructusTheme(dark = false) {
                WithSettings(settingsOpen, style, onStyle = { style = it }, onClose = { settingsOpen = false }) {
                    EditorScreen(
                        controller, photo, photo, onClose = {}, onDone = {},
                        onAuto = { taps++ },
                        autoStyle = style,
                        onAutoStyle = { style = it; applied.add(it) },
                        onSettings = { settingsOpen = true },
                    )
                }
            }
        }
    }

    private fun autoState() = compose.onNodeWithTag("auto").fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    @Test
    fun autoNamesTheStyleAndATapStaysATap() {
        compose.onNodeWithText("Rich").assertExists()
        assertEquals("Style Rich", autoState())
        compose.onNodeWithTag("auto").performClick()
        compose.waitForIdle()
        assertEquals(1, taps)
        compose.onNodeWithTag("auto-menu").assertDoesNotExist()
    }

    /** The long press has a name for accessibility services. */
    @Test
    fun theLongPressIsANamedAction() {
        val action = compose.onNodeWithTag("auto").fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals("Choose Auto style", action.label)
    }

    @Test
    fun aLongPressOpensTheMenuAndAChoiceAppliesIt() {
        compose.onNodeWithTag("auto").performTouchInput { longClick() }
        compose.onNodeWithTag("menu-rich").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("menu-c").assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Light and clear").assertExists()
        compose.onNodeWithTag("menu-c").performClick()
        compose.waitForIdle()
        assertEquals(listOf(AutoStyle.BRIGHT), applied)
        assertEquals(0, taps)
        compose.onNodeWithTag("auto-menu").assertDoesNotExist()
        assertEquals("Style Bright", autoState())
    }

    @Test
    fun theGearOpensThePageAndAChoiceThereDoesNotApply() {
        val auto = compose.onNodeWithTag("auto").fetchSemanticsNode().boundsInRoot.center
        compose.onNodeWithTag("settings").assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp).performClick()
        compose.onNodeWithText("Settings").assertExists()
        // The editor under the page is out of reach: a touch where Auto lies ends on the page.
        compose.onAllNodes(isRoot()).onFirst().performTouchInput { click(auto) }
        compose.waitForIdle()
        assertEquals(0, taps)
        compose.onNodeWithTag("style-rich").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("style-c").assertIsNotSelected().performClick()
        compose.onNodeWithTag("style-c").assertIsSelected()
        compose.onNodeWithTag("style-rich").assertIsNotSelected()
        assertEquals(emptyList<AutoStyle>(), applied)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals("Style Bright", autoState())
        assertEquals(0, taps)
    }

    /** Back leads from the page into the editor as it was: tool and values stay. */
    @Test
    fun systemBackClosesThePageAndKeepsTheEditor() {
        compose.onNodeWithText("Contrast").performClick()
        compose.onNodeWithTag("more").performClick()
        compose.onNodeWithTag("settings").performClick()
        compose.waitForIdle()
        assertEquals(true, settingsOpen)
        compose.onNodeWithTag("style-rich").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(false, settingsOpen)
        compose.onNodeWithTag("style-rich").assertDoesNotExist()
        compose.onNodeWithTag("auto").assertExists()
        assertEquals(1, controller.live[Adjustment.CONTRAST])
        assertEquals(Adjustment.CONTRAST, controller.selected)
    }
}
