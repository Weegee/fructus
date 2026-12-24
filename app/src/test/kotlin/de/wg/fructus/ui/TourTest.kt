// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import de.wg.fructus.io.Tour
import de.wg.fructus.io.TourState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import de.wg.fructus.io.Preferences
import java.io.File

/**
 * The introduction tour: it starts once, can be asked for again, shows only what is new after an update, and
 * every step finds its element without covering it. The images of each step land in app/build/screenshots/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TourTest {
    @get:Rule
    val compose = createComposeRule()

    private val prefs get() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("tour", Context.MODE_PRIVATE)
    private val all = TourStep.entries.map { it.id }

    @Before
    fun clear() {
        prefs.edit().clear().commit()
    }

    @Test
    fun theTourStartsByItselfOnce() {
        val state = TourState(prefs, all)
        assertEquals(Tour(all), state.automatic())
        state.finish()
        assertNull(TourState(prefs, all).automatic())
    }

    @Test
    fun itCanBeAskedForAgain() {
        TourState(prefs, all).finish()
        assertEquals(Tour(all), TourState(prefs, all).replay())
    }

    @Test
    fun anUpdateShowsOnlyWhatIsNew() {
        TourState(prefs, listOf("auto", "done")).finish()
        assertEquals(Tour(listOf("new"), isNew = true), TourState(prefs, listOf("auto", "new", "done")).automatic())
    }

    @Test
    fun anUpdateShowsAtMostTheThreeLatest() {
        TourState(prefs, listOf("a")).finish()
        assertEquals(listOf("c", "d", "e"), TourState(prefs, listOf("a", "b", "c", "d", "e")).automatic()?.ids)
    }

    @Test
    fun anInterruptedFirstTourGoesOnWhereItStopped() {
        TourState(prefs, all).run { automatic(); mark(all[0]); mark(all[1]) }
        assertEquals(Tour(all, start = 2), TourState(prefs, all).automatic())
    }

    @Test
    fun brokenStateMeansNoTour() {
        prefs.edit().putString("seen", "auto").commit()
        assertNull(TourState(prefs, all).automatic())
    }

    private fun show(dark: Boolean = false, fontScale: Float = 1f, controller: EditorController = EditorController()): TourController {
        RuntimeEnvironment.setFontScale(fontScale)
        val tour = TourController(prefs)
        compose.setContent {
            FructusTheme(dark = dark) {
                TourHost(tour) {
                    val photo = remember { samplePhoto().asImageBitmap() }
                    EditorScreen(controller, photo, photo, onClose = {}, onDone = {})
                }
            }
        }
        compose.runOnIdle { tour.startAutomatic() }
        compose.waitForIdle()
        return tour
    }

    /** Walks the whole tour; each card is on screen and leaves its element free. */
    private fun walk(tour: TourController, images: String? = null) {
        TourStep.entries.forEach { step ->
            compose.waitForIdle()
            assertEquals(step, tour.step)
            val element = tour.bounds[step]
            assertNotNull("$step has no element", element)
            assertFalse("$step has an empty element", element!!.isEmpty)
            val card = compose.onNodeWithTag("tour-card").fetchSemanticsNode().boundsInRoot
            assertFalse("$step: the card $card covers $element", card.overlaps(element))
            val next = compose.onNodeWithTag("tour-next").fetchSemanticsNode()
            assertEquals("$step: the button is cut off", next.size.height.toFloat(), next.boundsInRoot.height, 1f)
            if (images != null) capture("tour-$images-${tour.position}-${step.id}")
            compose.onNodeWithTag("tour-next").performClick()
        }
        compose.waitForIdle()
        assertNull(tour.step)
        assertNull(TourState(prefs, all).automatic())
    }

    private fun capture(name: String) {
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        compose.mainClock.advanceTimeBy(1_000)
        compose.runOnIdle { view.rootView.invalidate(); view.invalidate() }
        shadowOf(Looper.getMainLooper()).idle()
        val file = File("build/screenshots/$name.png")
        compose.onRoot().captureRoboImage(file)
        assertTrue(file.length() > 0)
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun englishLight() = walk(show(), "en-light")

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun englishDark() = walk(show(dark = true), "en-dark")

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun germanLight() = walk(show(), "de-light")

    @Test @Config(qualifiers = "de-w360dp-h800dp-night-xhdpi")
    fun germanDark() = walk(show(dark = true), "de-dark")

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun largeTextInPortrait() = walk(show(fontScale = 2f), "de-font200")

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-xhdpi")
    fun largeTextInLandscape() = walk(show(fontScale = 2f), "de-landscape-font200")

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun usingTheElementGoesOn() {
        val tour = show()
        compose.onNodeWithTag("auto").performClick()
        compose.waitForIdle()
        assertEquals(TourStep.COMPARE, tour.step)
        compose.onNodeWithTag("compare").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(TourStep.AREAS, tour.step)
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun leavingEarlySaysWhereTheTourIs() {
        val tour = show()
        var told = 0
        compose.runOnIdle { tour.onLeftEarly = { told++ } }
        compose.onNodeWithTag("tour-end").performClick()
        compose.waitForIdle()
        assertEquals(1, told)
        compose.runOnIdle { tour.replay() }
        repeat(TourStep.entries.size) { compose.onNodeWithTag("tour-next").performClick() }
        compose.waitForIdle()
        assertEquals(1, told)
    }

    private fun reachable() = listOf("auto", "compare", "area-crop", "done", "settings")
        .filter { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }

    /** What TalkBack can see is what it can activate: the element of the step and the card, nothing else. */
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun talkBackSeesOnlyTheElementOfTheStepAndTheCard() {
        show()
        listOf("auto", "compare", "area-crop", "done", "settings").forEach { open ->
            compose.waitForIdle()
            assertEquals(listOf(open), reachable())
            listOf("Close", "Undo", "Redo", "Reset").forEach { compose.onNodeWithContentDescription(it).assertDoesNotExist() }
            compose.onNodeWithText("Reset").assertDoesNotExist()
            compose.onNodeWithText("Exposure").assertDoesNotExist()
            compose.onNodeWithTag("tour-next").performClick()
        }
        compose.waitForIdle()
        assertEquals(listOf("auto", "compare", "area-crop", "done", "settings"), reachable())
    }

    /** TalkBack and keys use the click action, not a pointer. */
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun usingTheElementByItsActionGoesOn() {
        val tour = show()
        fun activate(tag: String) {
            compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
        }
        activate("auto")
        assertEquals(TourStep.COMPARE, tour.step)
        activate("compare")
        assertEquals("the original is still shown", TourStep.COMPARE, tour.step)
        activate("compare")
        assertEquals(TourStep.AREAS, tour.step)
        activate("area-crop")
        assertEquals(TourStep.DONE, tour.step)
        activate("done")
        assertEquals(TourStep.SETTINGS, tour.step)
        activate("settings")
        assertNull(tour.step)
    }

    /** A keyboard does the Compare step as TalkBack does: the tour goes on once the original is off again. */
    @OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun usingCompareByKeyGoesOn() {
        val controller = EditorController()
        lateinit var input: InputModeManager
        val tour = TourController(prefs)
        compose.setContent {
            input = LocalInputModeManager.current
            FructusTheme {
                TourHost(tour) {
                    val photo = remember { samplePhoto().asImageBitmap() }
                    EditorScreen(controller, photo, photo, onClose = {}, onDone = {})
                }
            }
        }
        compose.runOnIdle {
            assertTrue(input.requestInputMode(InputMode.Keyboard))
            tour.startAutomatic()
        }
        compose.onNodeWithTag("tour-next").performClick()
        compose.onNodeWithTag("compare").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("compare").performKeyInput { pressKey(Key.Spacebar) }
        compose.runOnIdle {
            assertTrue(controller.comparing)
            assertEquals(TourStep.COMPARE, tour.step)
        }
        compose.onNodeWithTag("compare").performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle {
            assertFalse(controller.comparing)
            assertEquals(TourStep.AREAS, tour.step)
        }
    }

    /** TalkBack switches Compare on and off; leaving its step must not keep the original on screen. */
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun compareSwitchedOnEndsWithItsStep() {
        val controller = EditorController()
        val tour = show(controller = controller)
        listOf("tour-next", "tour-back", "tour-end").forEach { button ->
            compose.runOnIdle { tour.replay() }
            compose.onNodeWithTag("tour-next").performClick()
            compose.onNodeWithTag("compare").performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle { assertTrue("$button: Compare is not on", controller.comparing) }
            compose.onNodeWithTag(button).performClick()
            compose.runOnIdle { assertFalse("$button: the original is still shown", controller.comparing) }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun theKeyboardStaysInTheStepAndGetsItsPlaceBack() {
        val tour = TourController(prefs)
        lateinit var focus: FocusManager
        lateinit var input: InputModeManager
        compose.setContent {
            focus = LocalFocusManager.current
            input = LocalInputModeManager.current
            FructusTheme {
                TourHost(tour) {
                    val photo = remember { samplePhoto().asImageBitmap() }
                    EditorScreen(remember { EditorController() }, photo, photo, onClose = {}, onDone = {})
                }
            }
        }
        compose.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        compose.onNodeWithContentDescription("Close").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithContentDescription("Close").assertIsFocused()
        compose.runOnIdle { tour.startAutomatic() }
        compose.waitForIdle()
        compose.onNodeWithTag("tour-next").assertIsFocused()
        // Round the whole screen: the focus is only ever on the card or on Auto.
        val seen = mutableSetOf<String>()
        repeat(12) {
            compose.runOnIdle { focus.moveFocus(FocusDirection.Next) }
            compose.waitForIdle()
            val node = compose.onNode(isFocused()).fetchSemanticsNode()
            seen += node.config.getOrNull(SemanticsProperties.TestTag) ?: "other: ${node.config}"
        }
        assertEquals(setOf("auto", "tour-end", "tour-next"), seen)
        compose.runOnIdle { tour.leave() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close").assertIsFocused()
    }

    /** The last step opens Settings: giving the focus back must not reach the editor behind that page. */
    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun theLastStepLeavesTheFocusOnSettings() {
        val tour = TourController(prefs)
        var open by mutableStateOf(false)
        lateinit var input: InputModeManager
        compose.setContent {
            input = LocalInputModeManager.current
            FructusTheme {
                WithSettings(open, Preferences(), {}, { open = false }) {
                    TourHost(tour) {
                        val photo = remember { samplePhoto().asImageBitmap() }
                        EditorScreen(remember { EditorController() }, photo, photo, onClose = {}, onDone = {}, onSettings = { open = true })
                    }
                }
            }
        }
        compose.runOnIdle { assertTrue(input.requestInputMode(InputMode.Keyboard)) }
        compose.onNodeWithContentDescription("Close").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.runOnIdle { tour.startAutomatic() }
        repeat(TourStep.entries.size - 1) { compose.onNodeWithTag("tour-next").performClick() }
        compose.onNodeWithTag("settings").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertNull(tour.step)
        compose.onNodeWithTag("settings-back").assertIsFocused()
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun theRestTakesNoTouch() {
        val tour = show()
        val compare = tour.bounds.getValue(TourStep.COMPARE).center
        compose.onNodeWithTag("tour-shade").performTouchInput { click(compare) }
        compose.waitForIdle()
        assertEquals(TourStep.AUTO, tour.step)
    }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun backGoesOneStepAndEndsInTheFirst() {
        val tour = show()
        compose.onNodeWithTag("tour-next").performClick()
        compose.runOnIdle { tour.back() }
        assertEquals(TourStep.AUTO, tour.step)
        compose.runOnIdle { tour.back() }
        assertNull(tour.step)
        assertNull(TourState(prefs, all).automatic())
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun theSettingsEntryOpensTheTourAgainFromAnyArea() {
        TourState(prefs, all).finish()
        val tour = TourController(prefs)
        val controller = EditorController()
        var open by mutableStateOf(true)
        compose.setContent {
            FructusTheme {
                WithSettings(open, Preferences(), {}, { open = false }, onTour = { open = false; tour.replay() }) {
                    TourHost(tour) {
                        val photo = remember { samplePhoto().asImageBitmap() }
                        EditorScreen(controller, photo, photo, onClose = {}, onDone = {})
                    }
                }
            }
        }
        compose.runOnIdle { controller.selectArea(Area.CROP) }
        capture("tour-settings-de")
        compose.onNodeWithTag("tour-replay").performClick()
        compose.waitForIdle()
        assertEquals(TourStep.AUTO, tour.step)
        assertEquals(Area.ADJUST, controller.area)
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun aNewStepSaysSoAndIsLeftWithGotIt() {
        TourState(prefs, all - "compare").finish()
        val tour = show()
        assertEquals(TourStep.COMPARE, tour.step)
        compose.onNodeWithText("Neu: Vergleichen").assertExists()
        compose.onNodeWithTag("tour-end").assertDoesNotExist()
        capture("tour-new-de")
        compose.onNodeWithText("Verstanden").performClick()
        compose.waitForIdle()
        assertNull(tour.step)
    }
}
