// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.codec.SizeNote
import de.wg.fructus.io.FailureKind
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.io.ExportOptions
import de.wg.fructus.io.Preferences
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.AspectRatio
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.edit.History
import de.wg.fructus.core.render.FilterKeys
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the views for the render check: 448 and 360 dp wide, light, dark and text at 200 %;
 * the editor also in landscape (997 × 448 and 800 × 360 dp).
 * Files land in app/build/screenshots/; docs/development/building.md ("Screenshots of the views") says how to look at them.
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

    /** Writes the view to build/screenshots/ and fails when nothing is drawn on it. */
    private fun capture(name: String) {
        val file = File("build/screenshots/$name.png")
        // A view that rests after its first layout may not have been drawn yet: ask Android for a new frame.
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        compose.runOnIdle { view.rootView.invalidate(); view.invalidate() }
        shadowOf(Looper.getMainLooper()).idle()
        compose.onRoot().captureRoboImage(file)
        val image = ImageIO.read(file)
        val first = image.getRGB(0, 0)
        val drawn = (0 until image.height step 4).any { y -> (0 until image.width step 4).any { x -> image.getRGB(x, y) != first } }
        assertTrue("$name.png is blank", drawn)
    }

    private fun shoot(name: String, dark: Boolean, fontScale: Float = 1f, content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { FructusTheme(dark = dark) { content() } }
        capture(name)
    }

    @Composable
    private fun editor() {
        val photo = remember { samplePhoto().asImageBitmap() }
        val c = remember { editedController() }
        EditorScreen(c, photo, photo, onClose = {}, onDone = {})
    }

    /** Right after a tap on Auto: six sliders set and the message with Undo (variant B of fkernd). */
    @Composable
    private fun autoEditor() {
        val photo = remember { samplePhoto().asImageBitmap() }
        val c = remember { EditorController() }
        val outcome = remember {
            c.applyAuto(mapOf(Adjustment.EXPOSURE to 18, Adjustment.BRILLIANCE to 9, Adjustment.HIGHLIGHTS to -22,
                Adjustment.SHADOWS to 14, Adjustment.VIBRANCE to 11, Adjustment.WARMTH to -4))
        }
        var shown by remember { mutableStateOf<AutoOutcome?>(outcome) }
        EditorScreen(c, photo, photo, onClose = {}, onDone = {}, autoOutcome = shown, onAutoOutcomeShown = { shown = null })
    }

    private fun shootAuto(name: String, dark: Boolean, fontScale: Float = 1f, scrollToAuto: Boolean = false) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.mainClock.autoAdvance = false
        compose.setContent { FructusTheme(dark = dark) { autoEditor() } }
        compose.mainClock.advanceTimeBy(1_000)
        // In landscape at large text the upper part of the panel scrolls; Auto must be reachable there.
        if (scrollToAuto) {
            compose.mainClock.autoAdvance = true
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
            compose.onNodeWithTag("auto").assertIsDisplayed()
        }
        capture(name)
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun autoLight448() = shootAuto("auto-light-448", dark = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun autoDark448() = shootAuto("auto-dark-448", dark = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun autoLight360() = shootAuto("auto-light-360", dark = false)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun autoFont200at360() = shootAuto("auto-font200-360", dark = false, fontScale = 2f)

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun autoEnglishDark360() = shootAuto("auto-en-dark-360", dark = true)

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-xhdpi")
    fun autoLandscapeFont200() = shootAuto("auto-landscape-font200-800", dark = false, fontScale = 2f)

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-xhdpi")
    fun autoLandscapeFont200Scrolled() = shootAuto("auto-landscape-font200-800-scrolled", dark = false, fontScale = 2f, scrollToAuto = true)

    private fun shootSettings(name: String, dark: Boolean, fontScale: Float = 1f, preferences: Preferences = Preferences(),
        folderAvailable: Boolean = true,
    ) = shoot(name, dark, fontScale) { SettingsScreen(preferences, onChoose = {}, onBack = {}, folderAvailable = folderAvailable) }

    private val tripsFolder = CopyFolder.Picked("content://test/tree/trips", "Pictures/Ausflüge")

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun settingsFolderLight448() = shootSettings("settings-folder-light-448", dark = false,
        preferences = Preferences(tripsFolder, ExportQuality.SMALLER))

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun settingsFolderDark448() = shootSettings("settings-folder-dark-448", dark = true,
        preferences = Preferences(tripsFolder, ExportQuality.SMALLER))

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun settingsFolderMissingLight448() = shootSettings("settings-folder-missing-light-448", dark = false,
        preferences = Preferences(tripsFolder, ExportQuality.Level(63)), folderAvailable = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun settingsFolderMissingDark448() = shootSettings("settings-folder-missing-dark-448", dark = true,
        preferences = Preferences(tripsFolder, ExportQuality.Level(63)), folderAvailable = false)

    /** The debug log sits at the end of the page. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootDebugLog(name: String, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FructusTheme(dark = false) { SettingsScreen(Preferences(), onChoose = {}, onBack = {}) }
            }
        }
        compose.onNodeWithTag("debug-log-delete").performScrollTo()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun settingsDebugLog360() = shootDebugLog("settings-debug-log-360")

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun settingsDebugLogFont200() = shootDebugLog("settings-debug-log-font200-360", fontScale = 2f)

    /** The language dialog is its own window, so the whole screen is captured. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootLanguage(name: String, dark: Boolean, row: String) {
        compose.setContent { FructusTheme(dark = dark) { SettingsScreen(Preferences(), onChoose = {}, onBack = {}) } }
        compose.onNodeWithText(row).performScrollTo().performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun languageLight448() = shootLanguage("language-light-448", dark = false, row = "Sprache")

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun languageEnglishDark360() = shootLanguage("language-en-dark-360", dark = true, row = "Language")

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun settingsSmallerEnglish360() = shootSettings("settings-smaller-en-360", dark = false,
        preferences = Preferences(CopyFolder.Camera, ExportQuality.SMALLER, removeLocation = true))

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun settingsLight448() = shootSettings("settings-light-448", dark = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun settingsDark448() = shootSettings("settings-dark-448", dark = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun settingsFont200at360() = shootSettings("settings-font200-360", dark = false, fontScale = 2f)

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun settingsEnglishDark360() = shootSettings("settings-en-dark-360", dark = true)

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-xhdpi")
    fun settingsLandscapeFont200() = shootSettings("settings-landscape-font200-800", dark = false, fontScale = 2f)

    /** The crop area as the picked variant shows it: 4:3 frame, straightened by -3.5 degrees. */
    @Composable
    private fun cropEditor() {
        val photo = remember { samplePhoto().asImageBitmap() }
        val c = remember {
            val upright = ImageSize(photo.width, photo.height)
            val crop = Crop().withAspect(AspectRatio.R4_3, null, upright).withAngle(-35, upright)
            EditorController(History().commit(EditState.DEFAULT.withCrop(crop))).also { it.selectArea(Area.CROP) }
        }
        EditorScreen(c, photo, photo, onClose = {}, onDone = {})
    }

    @Composable
    private fun start(withDraft: Boolean) {
        val card = if (withDraft) DraftCard("PXL_20261128_090712.jpg", "28. Nov., 09:14", samplePhoto(192, 144).asImageBitmap()) else null
        StartScreen(card, onPickPhoto = {}, onOpenFile = {}, onContinue = {})
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun editorLight448() = shoot("editor-light-448", dark = false) { editor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun editorDark448() = shoot("editor-dark-448", dark = true) { editor() }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun editorFont200at360() = shoot("editor-font200-360", dark = false, fontScale = 2f) { editor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun editorFont200at448() = shoot("editor-font200-448", dark = false, fontScale = 2f) { editor() }

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun editorEnglishDark360() = shoot("editor-en-dark-360", dark = true) { editor() }

    @Test @Config(qualifiers = "de-w997dp-h448dp-land-xhdpi")
    fun editorLandscapeLight() = shoot("editor-landscape-light-997", dark = false) { editor() }

    @Test @Config(qualifiers = "de-w997dp-h448dp-land-night-xhdpi")
    fun editorLandscapeDark() = shoot("editor-landscape-dark-997", dark = true) { editor() }

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-xhdpi")
    fun editorLandscapeFont200() = shoot("editor-landscape-font200-800", dark = false, fontScale = 2f) { editor() }

    /** The filter area as variant A shows it: Matte at 70 %, tiles from the sheet of the pick (the real shader on a synthetic image). */
    @Composable
    private fun filterEditor(chosen: String? = "matte", area: Area = Area.FILTER, afterAuto: Boolean = false) {
        val photo = remember { samplePhoto().asImageBitmap() }
        val tiles = remember {
            val dir = java.io.File("../docs/development/views/filter/thumbs")
            FilterKeys.ALL.associateWith { key ->
                dir.resolve("$key.png").takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } ?: samplePhoto(160, 120)
            }
        }
        val c = remember {
            EditorController(History().commit(EditState.DEFAULT.withFilter(chosen, 70))).also { it.selectArea(area) }
        }
        val outcome = remember { if (afterAuto) c.applyAuto(mapOf(Adjustment.EXPOSURE to 18)) else null }
        EditorScreen(c, photo, photo, onClose = {}, onDone = {}, filterThumbnails = tiles, autoOutcome = outcome)
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun filterBrightLight448() = shoot("filter-bright-light-448", dark = false) { filterEditor(chosen = "bright") }

    /** A tap on Auto while Bright is on: the longest message of the editor. */
    private fun shootAutoBlocked(name: String, fontScale: Float = 1f) {
        compose.mainClock.autoAdvance = false
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { FructusTheme(dark = false) { filterEditor(chosen = "athletic", area = Area.ADJUST, afterAuto = true) } }
        compose.mainClock.advanceTimeBy(1_000)
        capture(name)
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun autoBlockedLight448() = shootAutoBlocked("auto-blocked-light-448")

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun autoBlockedFont200at360() = shootAutoBlocked("auto-blocked-font200-360", fontScale = 2f)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun filterLight448() = shoot("filter-light-448", dark = false) { filterEditor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun filterDark448() = shoot("filter-dark-448", dark = true) { filterEditor() }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun filterFont200at360() = shoot("filter-font200-360", dark = false, fontScale = 2f) { filterEditor() }

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun filterEnglishDark360() = shoot("filter-en-dark-360", dark = true) { filterEditor() }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun filterNoneLight360() = shoot("filter-none-light-360", dark = false) { filterEditor(chosen = null) }

    @Test @Config(qualifiers = "de-w997dp-h448dp-land-xhdpi")
    fun filterLandscapeLight() = shoot("filter-landscape-light-997", dark = false) { filterEditor() }

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-night-xhdpi")
    fun filterLandscapeFont200() = shoot("filter-landscape-font200-800", dark = true, fontScale = 2f) { filterEditor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun cropLight448() = shoot("crop-light-448", dark = false) { cropEditor() }

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun cropDark448() = shoot("crop-dark-448", dark = true) { cropEditor() }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun cropFont200at360() = shoot("crop-font200-360", dark = false, fontScale = 2f) { cropEditor() }

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun cropEnglishDark360() = shoot("crop-en-dark-360", dark = true) { cropEditor() }

    @Test @Config(qualifiers = "de-w997dp-h448dp-land-xhdpi")
    fun cropLandscapeLight() = shoot("crop-landscape-light-997", dark = false) { cropEditor() }

    @Test @Config(qualifiers = "de-w800dp-h360dp-land-night-xhdpi")
    fun cropLandscapeFont200() = shoot("crop-landscape-font200-800", dark = true, fontScale = 2f) { cropEditor() }

    /** The crop area while the right edge is dragged: the hint chip says the 4:3 shape is locked. */
    private fun shootCropHint(name: String, dark: Boolean, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        val photo = samplePhoto().asImageBitmap()
        val upright = ImageSize(photo.width, photo.height)
        val crop = Crop().withAspect(AspectRatio.R4_3, null, upright).withAngle(-35, upright)
        val controller = EditorController(History().commit(EditState.DEFAULT.withCrop(crop))).also { it.selectArea(Area.CROP) }
        compose.setContent { FructusTheme(dark = dark) { EditorScreen(controller, photo, photo, onClose = {}, onDone = {}) } }
        compose.waitForIdle()
        val size = compose.onNodeWithTag("crop-canvas").fetchSemanticsNode().size
        val rect = controller.live.crop.rect(upright)
        val margin = 28 * RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val frame = frameOnScreen(rect, fitView(rect, size.width.toFloat(), size.height.toFloat(), margin), size.width.toFloat(), size.height.toFloat())
        compose.onNodeWithTag("crop-canvas").performTouchInput {
            down(frame.centerRight)
            moveBy(Offset(-40f, 0f))
            moveBy(Offset(-40f, 0f))
        }
        compose.waitForIdle()
        capture(name)
        compose.onNodeWithTag("crop-canvas").performTouchInput { up() }
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun cropHintLight448() = shootCropHint("crop-hint-light-448", dark = false)

    @Test @Config(qualifiers = "en-w360dp-h800dp-night-xhdpi")
    fun cropHintEnglishDark360() = shootCropHint("crop-hint-en-dark-360", dark = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun cropHintFont200at360() = shootCropHint("crop-hint-font200-360", dark = false, fontScale = 2f)

    /** The aspect ratio sheet over the crop area; a sheet is its own window, so the whole screen is captured. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootAspectSheet(name: String, dark: Boolean, fontScale: Float = 1f) {
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent { FructusTheme(dark = dark) { cropEditor() } }
        compose.onNodeWithTag("shape").performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/screenshots/$name.png")
    }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun aspectSheetLight448() = shootAspectSheet("crop-sheet-light-448", dark = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun aspectSheetDark448() = shootAspectSheet("crop-sheet-dark-448", dark = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun aspectSheetFont200at360() = shootAspectSheet("crop-sheet-font200-360", dark = false, fontScale = 2f)

    /** The export sheet over the editor; a sheet is its own window, so the whole screen is captured. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shootSheet(name: String, dark: Boolean, fontScale: Float = 1f, screenshot: Boolean = false, formatPage: Boolean = false,
        failure: FailureKind? = null, note: SizeNote = SizeNote.NONE, quality: ExportQuality = ExportQuality.Optimal,
        folder: CopyFolder = CopyFolder.DEFAULT, folderAvailable: Boolean = true,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val state = ExportSheetState(
            format = if (screenshot) ImageFormat.PNG else ImageFormat.JPEG,
            options = ExportOptions(quality = quality),
            folder = folder,
            folderAvailable = folderAvailable,
            sizeText = when {
                failure != null -> null
                screenshot -> "1,4\u00A0MB"
                quality == ExportQuality.Optimal -> "4,2\u00A0MB"
                quality == ExportQuality.SMALLER -> "1,6\u00A0MB"
                else -> "1,1\u00A0MB"
            },
            optimalSizeText = if (quality == ExportQuality.Optimal) null else "4,2\u00A0MB",
            failed = failure != null,
            failure = failure,
            note = note,
            replace = if (screenshot) ReplaceState.Direct else ReplaceState.AfterPrompt,
            copyAndDelete = screenshot,
            busy = false,
            originalSizeText = if (screenshot) "1,1\u00A0MB" else "3,8\u00A0MB",
            canKeepHdr = !screenshot,
            hasLocation = !screenshot,
            smallerSizeText = if (screenshot) null else "1,6\u00A0MB",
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
    fun exportLight448() = shootSheet("export-light-448", dark = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun exportScreenshotDark448() = shootSheet("export-screenshot-dark-448", dark = true, screenshot = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun exportFont200at360() = shootSheet("export-font200-360", dark = false, fontScale = 2f)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun formatLight448() = shootSheet("format-light-448", dark = false, formatPage = true)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun formatDark448() = shootSheet("format-dark-448", dark = true, formatPage = true)

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun formatFont200at360() = shootSheet("format-font200-360", dark = false, fontScale = 2f, formatPage = true)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun formatSmallerLight448() = shootSheet("format-smaller-light-448", dark = false, formatPage = true, quality = ExportQuality.SMALLER)

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun formatSmallerDark448() = shootSheet("format-smaller-dark-448", dark = true, formatPage = true, quality = ExportQuality.SMALLER)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun formatFreeLight448() = shootSheet("format-free-light-448", dark = false, formatPage = true, quality = ExportQuality.Level(63))

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun formatFreeDark448() = shootSheet("format-free-dark-448", dark = true, formatPage = true, quality = ExportQuality.Level(63))

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun exportFolderMissingLight448() = shootSheet("export-folder-missing-light-448", dark = false,
        quality = ExportQuality.Level(63), folder = tripsFolder, folderAvailable = false)

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun startLight448() = shoot("start-light-448", dark = false) { start(withDraft = true) }

    @Test @Config(qualifiers = "de-w448dp-h998dp-night-xhdpi")
    fun startDark448() = shoot("start-dark-448", dark = true) { start(withDraft = true) }

    @Test @Config(qualifiers = "de-w360dp-h800dp-xhdpi")
    fun startFont200at360() = shoot("start-font200-360", dark = false, fontScale = 2f) { start(withDraft = true) }

    @Test @Config(qualifiers = "en-w360dp-h800dp-xhdpi")
    fun startEmptyEnglish360() = shoot("start-en-empty-360", dark = false) { start(withDraft = false) }

    @Test @Config(qualifiers = "de-w448dp-h998dp-xhdpi")
    fun exportFailedSpaceLight448() = shootSheet("export-error-space-light-448", dark = false, failure = FailureKind.SPACE)

    @Test @Config(qualifiers = "de-w360dp-h740dp-xhdpi")
    fun exportFailedLargeFont200at360() = shootSheet("export-error-large-font200-360", dark = false, fontScale = 2f, failure = FailureKind.TOO_LARGE)

    @Test @Config(qualifiers = "en-w360dp-h740dp-xhdpi")
    fun exportNoteLoweredEnglishDark360() = shootSheet("export-hint-en-dark-360", dark = true, note = SizeNote.LOWERED)
}
