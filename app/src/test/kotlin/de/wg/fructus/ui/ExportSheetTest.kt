// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.io.Blocked
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.io.ExportOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The export sheet (variant A) and its page "Format and size" in English. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w448dp-h998dp-xhdpi")
class ExportSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun state(
        format: ImageFormat = ImageFormat.JPEG,
        replace: ReplaceState = ReplaceState.AfterPrompt,
        screenshot: Boolean = false,
        size: String? = "4.2\u00A0MB",
    ) = ExportSheetState(format, ExportOptions(), size, failed = false, replace = replace,
        copyAndDelete = screenshot, busy = false, originalSizeText = "3.8\u00A0MB", canKeepHdr = format == ImageFormat.JPEG,
        hasLocation = format == ImageFormat.JPEG, smallerSizeText = "1.6\u00A0MB")

    @Test
    fun hiddenLocationAsksBeforeAndroidDoes() {
        val done = mutableListOf<String>()
        var sheet by mutableStateOf(state(replace = ReplaceState.AskLocation))
        compose.setContent {
            FructusTheme {
                ExportSheet(sheet, ExportActions(
                    onReplace = { sheet = sheet.copy(locationDialog = true) },
                    onLocationContinue = { done += "continue"; sheet = sheet.copy(locationDialog = false) },
                    onLocationDecline = { done += "decline"; sheet = sheet.copy(locationDialog = false) },
                ))
            }
        }
        compose.onNodeWithText("Asks once for access to the location").assertIsDisplayed()
        compose.onNode(hasText("Replace original") and hasClickAction()).assertIsEnabled().performClick()
        compose.onNodeWithText("Allow location access?").assertIsDisplayed()
        compose.onNodeWithText("Not now").performClick()
        compose.onNode(hasText("Replace original") and hasClickAction()).performClick()
        compose.onNodeWithText("Continue").performClick()
        assertEquals(listOf("decline", "continue"), done)
    }

    @Test
    fun photoShowsTheFourActions() {
        val done = mutableListOf<String>()
        compose.setContent {
            FructusTheme {
                ExportSheet(state(), ExportActions(onSaveCopy = { done += "save" }, onReplace = { done += "replace" },
                    onShare = { done += "share" }, onCopy = { done += "copy" }))
            }
        }
        compose.onNodeWithText("Save and share").assertIsDisplayed()
        compose.onNodeWithText("JPEG · Optimal · 4.2\u00A0MB · Location kept").assertIsDisplayed()
        compose.onNodeWithText("Overwrites the photo after one prompt from Android").assertIsDisplayed()
        for (label in listOf("Save as copy", "Replace original", "Share", "Copy to clipboard")) {
            compose.onNode(hasText(label) and hasClickAction(), useUnmergedTree = false).performClick()
        }
        assertEquals(listOf("save", "replace", "share", "copy"), done)
        compose.onNodeWithText("Copy and delete screenshot").assertDoesNotExist()
    }

    @Test
    fun replaceIsGreyedOutWithTheReason() {
        // T-ORIG-3: not writable means greyed out with a reason; saving a copy stays the default.
        compose.setContent { FructusTheme { ExportSheet(state(replace = ReplaceState.Unavailable(Blocked.NO_WRITE_ACCESS)), ExportActions()) } }
        compose.onNodeWithText("The app it came from only allows reading").assertIsDisplayed()
        compose.onNode(hasText("Replace original") and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("Save as copy") and hasClickAction()).assertIsEnabled()
    }

    @Test
    fun screenshotLeadsWithCopyAndDelete() {
        compose.setContent {
            FructusTheme { ExportSheet(state(ImageFormat.PNG, ReplaceState.Direct, screenshot = true, size = "1.4\u00A0MB"), ExportActions()) }
        }
        compose.onNodeWithText("Copy and delete screenshot").assertIsDisplayed()
        compose.onNodeWithText("PNG · lossless · 1.4\u00A0MB").assertIsDisplayed()
        compose.onNodeWithText("Overwrites the photo, no prompt").assertIsDisplayed()
        compose.onNodeWithText("Copy to clipboard").assertDoesNotExist()
    }

    @Test
    fun actionsWaitWhileTheExportRuns() {
        compose.setContent { FructusTheme { ExportSheet(state(size = null), ExportActions()) } }
        compose.onNodeWithText("JPEG · Optimal · calculating size… · Location kept").assertIsDisplayed()
        // Actions stay enabled; the view model runs them once the export is done.
        compose.onNode(hasText("Save as copy") and hasClickAction()).assertIsEnabled()
    }

    @Test
    fun formatPageChangesQualityAndLocation() {
        var options by mutableStateOf(ExportOptions())
        compose.setContent {
            FructusTheme {
                ExportSheet(state().copy(options = options), ExportActions(onOptions = { options = it }))
            }
        }
        compose.onNodeWithText("Format and size").performClick()
        // The original's size appears once; each option carries its own size in the same place.
        compose.onNodeWithText("JPEG like the original · 3.8\u00A0MB").assertIsDisplayed()
        compose.onNodeWithText("Looks like before · 4.2\u00A0MB").assertIsDisplayed()
        compose.onNodeWithText("May cost fine detail · 1.6\u00A0MB at quality 80").assertIsDisplayed()
        compose.onNodeWithText("Smaller").performClick()
        assertEquals(ExportQuality.Level(80), options.quality)
        compose.onNodeWithTag("quality").assertIsDisplayed()
        compose.onNodeWithText("Smaller file").assertIsDisplayed()
        compose.onNodeWithText("Better quality").assertIsDisplayed()
        compose.onNodeWithText("Remove location").performClick()
        assertTrue(options.removeLocation)
        compose.onNodeWithText("Keep HDR").performClick()
        assertEquals(false, options.keepHdr)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("JPEG · Smaller 80 · 4.2\u00A0MB · Location removed").assertIsDisplayed()
    }

    @Test
    fun everyOptionKeepsItsSizeWhenThePickChanges() {
        // A free value picked: its size is the live one, both presets show their own.
        compose.setContent {
            FructusTheme {
                ExportSheet(state(size = "1.1\u00A0MB").copy(options = ExportOptions(quality = ExportQuality.Level(60)), optimalSizeText = "4.2\u00A0MB"),
                    ExportActions())
            }
        }
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("Looks like before · 4.2\u00A0MB").assertIsDisplayed()
        compose.onNodeWithText("May cost fine detail · 1.6\u00A0MB at quality 80").assertIsDisplayed()
        compose.onNodeWithText("60 · 1.1\u00A0MB").assertIsDisplayed()
        compose.onNodeWithText("Optimal").assertIsNotSelected()
        compose.onNodeWithText("Smaller").assertIsNotSelected()
    }

    /** The slider is always there; it gives exactly its value, and a preset is marked only on its own value. */
    @Test
    fun theSliderGivesExactlyItsValue() {
        var options by mutableStateOf(ExportOptions())
        compose.setContent { FructusTheme { ExportSheet(state().copy(options = options), ExportActions(onOptions = { options = it })) } }
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("97 · 4.2\u00A0MB").assertIsDisplayed()
        fun slide(value: Int) {
            compose.onNodeWithTag("quality").performSemanticsAction(SemanticsActions.SetProgress) { it((value - 1) / 99f) }
            compose.waitForIdle()
        }
        slide(63)
        assertEquals(ExportQuality.Level(63), options.quality)
        compose.onNodeWithText("Optimal").assertIsNotSelected()
        compose.onNodeWithText("Smaller").assertIsNotSelected()
        slide(80)
        assertEquals(ExportQuality.SMALLER, options.quality)
        compose.onNodeWithText("Smaller").assertIsSelected()
        slide(97)
        assertEquals(ExportQuality.Optimal, options.quality)
        compose.onNodeWithText("Optimal").assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        options = options.copy(quality = ExportQuality.Level(63))
        compose.onNodeWithText("JPEG · Quality 63 · 4.2\u00A0MB · Location kept").assertIsDisplayed()
    }

    /** Lossless formats have no number on Optimal; on WebP 97 is a lossy value of its own. */
    @Test
    fun aWebpStandsAtLosslessAndKeepsEveryValue() {
        var options by mutableStateOf(ExportOptions())
        compose.setContent { FructusTheme { ExportSheet(state(ImageFormat.WEBP).copy(options = options), ExportActions(onOptions = { options = it })) } }
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("lossless · 4.2\u00A0MB").assertIsDisplayed()
        compose.onNodeWithTag("quality").performSemanticsAction(SemanticsActions.SetProgress) { it(96f / 99f) }
        compose.waitForIdle()
        assertEquals(ExportQuality.Level(97), options.quality)
    }

    @Test
    fun aMissingFolderIsNamedWithWhereTheCopyGoes() {
        val folder = CopyFolder.Picked("content://test/tree/trips", "DCIM/Trips")
        compose.setContent { FructusTheme { ExportSheet(state().copy(folder = folder, folderAvailable = false), ExportActions()) } }
        compose.onNodeWithText("in Pictures/Fructus, because DCIM/Trips is unavailable").assertIsDisplayed()
    }

    @Test
    fun unknownSizesShowCalculatingInTheSameSlot() {
        compose.setContent { FructusTheme { ExportSheet(state(size = null).copy(smallerSizeText = null), ExportActions()) } }
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("Looks like before · calculating size…").assertIsDisplayed()
        compose.onNodeWithText("May cost fine detail · calculating size…").assertIsDisplayed()
    }

    @Test
    fun shareAndCopySayWhatTheyDo() {
        compose.setContent { FructusTheme { ExportSheet(state(), ExportActions()) } }
        compose.onNodeWithText("Send the edited photo to another app").assertIsDisplayed()
        compose.onNodeWithText("Paste it into a chat or note").assertIsDisplayed()
    }

    @Test
    fun goneOriginalSaysWhatToDoInsteadOfBeingBlank() {
        compose.setContent { FructusTheme { ExportSheet(state(replace = ReplaceState.Unavailable(Blocked.SOURCE_GONE)), ExportActions()) } }
        compose.onNodeWithText("Original no longer available. Use Save as copy.").assertIsDisplayed()
        compose.onNode(hasText("Replace original") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun pngHasNoSmallerAndNoHdr() {
        compose.setContent { FructusTheme { ExportSheet(state(ImageFormat.PNG), ExportActions()) } }
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("PNG is always saved lossless").assertIsDisplayed()
        compose.onNodeWithTag("quality").assertIsNotEnabled()
        compose.onNodeWithText("lossless · 4.2\u00A0MB").assertIsDisplayed()
        compose.onNodeWithText("Keep HDR").assertDoesNotExist()
        compose.onNodeWithText("Remove location").assertDoesNotExist()
    }

    @Test
    fun heicSaysItBecomesJpeg() {
        compose.setContent {
            FructusTheme { ExportSheet(state(ImageFormat.HEIF, ReplaceState.Unavailable(Blocked.FORMAT_CHANGES)), ExportActions()) }
        }
        compose.onNodeWithText("HEIC is saved as JPEG").assertIsDisplayed()
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("JPEG, because HEIC can't be saved · 3.8\u00A0MB").assertIsDisplayed()
    }
}
