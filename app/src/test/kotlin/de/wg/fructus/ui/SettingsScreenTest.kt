// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.app.LocaleManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.io.AppLanguage
import de.wg.fructus.io.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The settings page behind the gear. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w448dp-h998dp-xhdpi")
class SettingsScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val controller = EditorController()
    private var preferences by mutableStateOf(Preferences())
    private var settingsOpen by mutableStateOf(false)
    private var taps = 0
    private var picks = 0
    private var folderAvailable by mutableStateOf(true)

    @Before
    fun show() {
        val photo = samplePhoto().asImageBitmap()
        compose.setContent {
            FructusTheme(dark = false) {
                WithSettings(settingsOpen, preferences, onChoose = { preferences = it }, onClose = { settingsOpen = false },
                    folderAvailable = folderAvailable, onPickFolder = { picks++ }) {
                    EditorScreen(controller, photo, photo, onClose = {}, onDone = {}, onAuto = { taps++ }, onSettings = { settingsOpen = true })
                }
            }
        }
    }

    /** One tap is one Auto; there is nothing else on the button. */
    @Test
    fun autoIsAPlainButton() {
        compose.onNodeWithTag("auto").performClick()
        compose.waitForIdle()
        assertEquals(1, taps)
        assertEquals(null, compose.onNodeWithTag("auto").fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.OnLongClick) { null })
    }

    @Test
    fun theGearOpensThePageAndTheEditorIsOutOfReach() {
        val auto = compose.onNodeWithTag("auto").fetchSemanticsNode().boundsInRoot.center
        compose.onNodeWithTag("settings").assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp).performClick()
        compose.onNodeWithText("Settings").assertExists()
        // A touch where Auto lies ends on the page.
        compose.onAllNodes(isRoot()).onFirst().performTouchInput { click(auto) }
        compose.waitForIdle()
        assertEquals(0, taps)
    }

    @Test
    fun everyChoiceIsKeptAtOnce() {
        settingsOpen = true
        compose.onNodeWithTag("remove-location").assertIsOff().performClick()
        compose.onNodeWithTag("remove-location").assertIsOn()
        compose.onNodeWithTag("quality-optimal").assertIsSelected()
        compose.onNodeWithTag("quality").assertExists()
        compose.onNodeWithText("97").assertExists()
        compose.onNodeWithTag("quality-smaller").performClick().assertIsSelected()
        assertEquals(Preferences(quality = ExportQuality.SMALLER, removeLocation = true), preferences)
        slide(63)
        assertEquals(ExportQuality.Level(63), preferences.quality)
        compose.onNodeWithTag("quality-optimal").assertIsNotSelected()
        compose.onNodeWithTag("quality-smaller").assertIsNotSelected()
        slide(80)
        compose.onNodeWithTag("quality-smaller").assertIsSelected()
        slide(97)
        assertEquals(ExportQuality.Optimal, preferences.quality)
        compose.onNodeWithTag("quality-optimal").assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals(false, settingsOpen)
    }

    private fun slide(value: Int) {
        compose.onNodeWithTag("quality").performSemanticsAction(SemanticsActions.SetProgress) { it((value - 1) / 99f) }
        compose.waitForIdle()
    }

    @Test
    fun theFolderRowNamesTheFolderAndOpensThePicker() {
        settingsOpen = true
        compose.onNodeWithTag("folder").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, picks)
        compose.onNodeWithText("Pictures/Fructus").assertExists()
        compose.onNodeWithTag("folder-default").assertDoesNotExist()
        preferences = preferences.copy(folder = CopyFolder.Picked("content://test/tree/trips", "Pictures/Trips"))
        compose.onNodeWithText("Pictures/Trips").assertExists()
        compose.onNodeWithText("Not available, so copies go to Pictures/Fructus.").assertDoesNotExist()
        folderAvailable = false
        compose.onNodeWithText("Not available, so copies go to Pictures/Fructus.").assertExists()
        compose.onNodeWithText("Use Pictures/Fructus").performClick()
        assertEquals(CopyFolder.Fructus, preferences.folder)
        compose.onNodeWithTag("folder-default").assertDoesNotExist()
    }

    /** A phone that saves beside the camera photos keeps doing so, and the row shows it. */
    @Test
    fun theCameraFolderOfVersion06IsShownWithTheWayBack() {
        preferences = Preferences(CopyFolder.Camera)
        settingsOpen = true
        compose.onNodeWithText("DCIM/Camera").assertExists()
        compose.onNodeWithTag("folder-default").assertExists()
    }

    /** The choice is Android's own per-app language: the row reads it from there. */
    @Test
    fun theLanguageIsChosenInADialog() {
        val locales = compose.activity.getSystemService(LocaleManager::class.java)
        settingsOpen = true
        compose.onNodeWithTag("language").performScrollTo().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("System default").assertExists()
        compose.onNodeWithTag("language").performClick()
        compose.onNodeWithTag("language-system").assertIsSelected()
        compose.onNodeWithText("English").assertExists()
        compose.onNodeWithText("Deutsch").performClick()
        compose.waitForIdle()
        assertEquals("de", locales.applicationLocales.toLanguageTags())
        compose.onNodeWithTag("language-de").assertDoesNotExist()
        compose.onNodeWithText("Deutsch").assertExists()
        compose.onNodeWithTag("language").performClick()
        compose.onNodeWithTag("language-de").assertIsSelected()
        compose.onNodeWithTag("language-system").performClick()
        compose.waitForIdle()
        assertTrue(locales.applicationLocales.isEmpty)
        compose.onNodeWithText("System default").assertExists()
    }

    /** One list of languages, read from the file Android's settings use. */
    @Test
    fun theOfferedLanguagesAreThoseOfTheLocaleConfig() {
        assertEquals(listOf("en", "de"), AppLanguage.offered(compose.activity))
        assertEquals(listOf("English", "Deutsch"), AppLanguage.offered(compose.activity).map(AppLanguage::nameOf))
    }

    /** Back leads from the page into the editor as it was: tool and values stay. */
    @Test
    fun systemBackClosesThePageAndKeepsTheEditor() {
        compose.onNodeWithText("Contrast").performClick()
        compose.onNodeWithTag("more").performClick()
        compose.onNodeWithTag("settings").performClick()
        compose.waitForIdle()
        assertEquals(true, settingsOpen)
        compose.onNodeWithTag("folder").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(false, settingsOpen)
        compose.onNodeWithTag("folder").assertDoesNotExist()
        compose.onNodeWithTag("auto").assertExists()
        assertEquals(1, controller.live[Adjustment.CONTRAST])
        assertEquals(Adjustment.CONTRAST, controller.selected)
    }
}
