// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.io.ExportOptions
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.History
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the views for the render check: 448 and 360 dp wide, light, dark and text at 200 %;
 * the editor also in landscape (997 × 448 and 800 × 360 dp).
 * Files land in app/build/screenshots/; docs/entwicklung/ui.md says how to look at them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun editedController(): EditorController {
        val s = EditState.DEFAULT.with(Adjustment.EXPOSURE, 26).with(Adjustment.BRILLIANCE, 12)
            .with(Adjustment.HIGHLIGHTS, -30).with(Adjustment.SHADOWS, 18).with(Adjustment.VIBRANCE, 15)
        return EditorController(History().commit(s))
    }

    private fun shoot(name: String, dark: Boolean, fontScale: Float = 1f, content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { FructusTheme(dark = dark) { content() } }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Composable
    private fun editor() {
        val photo = remember { samplePhoto().asImageBitmap() }
        val c = remember { editedController() }
        EditorScreen(c, photo, photo, onClose = {}, onDone = {})
    }

    @Composable
    private fun start(withDraft: Boolean) {
        val card = if (withDraft) DraftCard("PXL_20261128_090712.jpg", "28. Nov., 09:14", samplePhoto(192, 144).asImageBitmap()) else null
        StartScreen(card, onPickPhoto = {}, onOpenFile = {}, onContinue = {})
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun editorLight448() = shoot("editor-hell-448", dark = false) { editor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun editorDark448() = shoot("editor-dunkel-448", dark = true) { editor() }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun editorFont200at360() = shoot("editor-schrift200-360", dark = false, fontScale = 2f) { editor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun editorFont200at448() = shoot("editor-schrift200-448", dark = false, fontScale = 2f) { editor() }

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun editorEnglishDark360() = shoot("editor-en-dunkel-360", dark = true) { editor() }

    @Test @Config(qualifiers = "de-w997dp-h448dp-land-xhdpi")
    fun editorLandscapeLight() = shoot("editor-quer-hell-997", dark = false) { editor() }

    @Test @Config(qualifiers = "de-w997dp-h448dp-land-night-xhdpi")
    fun editorLandscapeDark() = shoot("editor-quer-dunkel-997", dark = true) { editor() }

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-xhdpi")
    fun editorLandscapeFont200() = shoot("editor-quer-schrift200-800", dark = false, fontScale = 2f) { editor() }

    /** The export sheet over the editor; a sheet is its own window, so the whole screen is captured. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootSheet(name: String, dark: Boolean, fontScale: Float = 1f, screenshot: Boolean = false, formatPage: Boolean = false) {
        RuntimeEnvironment.setFontScale(fontScale)
        val state = ExportSheetState(
            format = if (screenshot) ImageFormat.PNG else ImageFormat.JPEG,
            options = ExportOptions(),
            sizeText = if (screenshot) "1,4\u00A0MB" else "4,2\u00A0MB",
            failed = false,
            replace = if (screenshot) ReplaceState.Direct else ReplaceState.AfterPrompt,
            copyAndDelete = screenshot,
            busy = false,
            originalSizeText = if (screenshot) "1,1\u00A0MB" else "3,8\u00A0MB",
            canKeepHdr = !screenshot,
            hasLocation = !screenshot,
            otherSizeText = if (screenshot) null else "1,6\u00A0MB",
        )
        compose.setContent {
            FructusTheme(dark = dark) {
                editor()
                ExportSheet(state, ExportActions())
            }
        }
        if (formatPage) compose.onNodeWithText("Format und Größe").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun exportLight448() = shootSheet("export-hell-448", dark = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun exportScreenshotDark448() = shootSheet("export-screenshot-dunkel-448", dark = true, screenshot = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun exportFont200at360() = shootSheet("export-schrift200-360", dark = false, fontScale = 2f)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun formatLight448() = shootSheet("format-hell-448", dark = false, formatPage = true)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun formatDark448() = shootSheet("format-dunkel-448", dark = true, formatPage = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun formatFont200at360() = shootSheet("format-schrift200-360", dark = false, fontScale = 2f, formatPage = true)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun startLight448() = shoot("start-hell-448", dark = false) { start(withDraft = true) }

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun startDark448() = shoot("start-dunkel-448", dark = true) { start(withDraft = true) }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun startFont200at360() = shoot("start-schrift200-360", dark = false, fontScale = 2f) { start(withDraft = true) }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun startEmptyEnglish360() = shoot("start-en-leer-360", dark = false) { start(withDraft = false) }
}
