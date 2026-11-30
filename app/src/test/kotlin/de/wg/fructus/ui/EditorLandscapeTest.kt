// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import de.wg.fructus.core.edit.Adjustment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Landscape on a phone (vky-m86): the image stays visible left of the controls. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w997dp-h448dp-land-xhdpi")
class EditorLandscapeTest {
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

    @Test
    fun imageIsShownLeftOfTheControls() {
        val image = compose.onNodeWithTag("image").assertIsDisplayed().getBoundsInRoot()
        val more = compose.onNodeWithTag("more").assertIsDisplayed().getBoundsInRoot()
        assertTrue("image ${image.right - image.left} wide", image.right - image.left > 400.dp)
        assertTrue("image ends at ${image.right}, controls start at ${more.left}", image.right <= more.left)
    }

    @Test
    fun controlsWorkAsInPortrait() {
        compose.onNodeWithText("Contrast").performClick()
        compose.onNodeWithTag("more").performClick()
        assertEquals(1, controller.live[Adjustment.CONTRAST])
        compose.onNodeWithText("Adjust").assertIsDisplayed()
    }
}
