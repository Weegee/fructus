// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
        size: String? = "4.2 MB",
    ) = ExportSheetState(format, ExportOptions(), size, failed = false, replace = replace,
        copyAndDelete = screenshot, busy = false, originalSizeText = "3.8 MB", canKeepHdr = format == ImageFormat.JPEG)

    @Test
    fun photoShowsTheFourActions() {
        val done = mutableListOf<String>()
        compose.setContent {
            FructusTheme {
                ExportSheet(state(), ExportActions(onSaveCopy = { done += "save" }, onReplace = { done += "replace" },
                    onShare = { done += "share" }, onCopy = { done += "copy" }))
            }
        }
        compose.onNodeWithText("JPEG · Optimal · 4.2 MB").assertIsDisplayed()
        compose.onNodeWithText("Android asks once").assertIsDisplayed()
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
            FructusTheme { ExportSheet(state(ImageFormat.PNG, ReplaceState.Direct, screenshot = true, size = "1.4 MB"), ExportActions()) }
        }
        compose.onNodeWithText("Copy and delete screenshot").assertIsDisplayed()
        compose.onNodeWithText("PNG · lossless · 1.4 MB").assertIsDisplayed()
        compose.onNodeWithText("Without a prompt").assertIsDisplayed()
        compose.onNodeWithText("Copy to clipboard").assertDoesNotExist()
    }

    @Test
    fun actionsWaitWhileTheExportRuns() {
        compose.setContent { FructusTheme { ExportSheet(state(size = null), ExportActions()) } }
        compose.onNodeWithText("JPEG · Optimal · calculating size…").assertIsDisplayed()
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
        compose.onNodeWithText("JPEG like the original").assertIsDisplayed()
        compose.onNodeWithText("4.2 MB instead of 3.8 MB in the original.").assertIsDisplayed()
        compose.onNodeWithText("Smaller").performClick()
        assertEquals(ExportQuality.Smaller(80), options.quality)
        compose.onNodeWithTag("quality").assertIsDisplayed()
        compose.onNodeWithText("Remove location").performClick()
        assertTrue(options.removeLocation)
        compose.onNodeWithText("Keep HDR").performClick()
        assertEquals(false, options.keepHdr)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("JPEG · Smaller 80 · 4.2 MB · no location").assertIsDisplayed()
    }

    @Test
    fun pngHasNoSmallerAndNoHdr() {
        compose.setContent { FructusTheme { ExportSheet(state(ImageFormat.PNG), ExportActions()) } }
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("PNG is always saved lossless").assertIsDisplayed()
        compose.onNodeWithText("Keep HDR").assertDoesNotExist()
    }

    @Test
    fun heicSaysItBecomesJpeg() {
        compose.setContent {
            FructusTheme { ExportSheet(state(ImageFormat.HEIF, ReplaceState.Unavailable(Blocked.FORMAT_CHANGES)), ExportActions()) }
        }
        compose.onNodeWithText("HEIC is saved as JPEG").assertIsDisplayed()
        compose.onNodeWithText("Format and size").performClick()
        compose.onNodeWithText("JPEG, because HEIC can't be saved").assertIsDisplayed()
    }
}
