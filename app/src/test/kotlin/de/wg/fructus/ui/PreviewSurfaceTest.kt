// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the editor does with a [PreviewSurfaceHost]; the drawing to the surface itself is only testable on the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w448dp-h998dp-xhdpi")
class PreviewSurfaceTest {
    @get:Rule
    val compose = createComposeRule()

    private class Host(wanted: Boolean) : PreviewSurfaceHost {
        override var wanted by mutableStateOf(wanted)
        override var frameSize by mutableStateOf<IntSize?>(null)
        override fun attach(surface: Surface) = Unit
        override fun detach() = Unit
    }

    private fun show(host: PreviewSurfaceHost?) {
        val photo = samplePhoto().asImageBitmap()
        compose.setContent {
            FructusTheme(dark = false) {
                EditorScreen(EditorController(), photo, photo, onClose = {}, onDone = {}, previewSurface = host)
            }
        }
    }

    @Test
    fun theBitmapStaysTheFallbackWhileTheSurfaceHasNoFrame() {
        val host = Host(wanted = true)
        show(host)
        compose.onNodeWithTag("image").assertIsDisplayed()
    }

    @Test
    fun aSurfaceThatIsNotWantedLeavesTheBitmapPath() {
        val host = Host(wanted = false)
        show(host)
        host.frameSize = IntSize(800, 600)
        compose.waitForIdle()
        compose.onNodeWithTag("image").assertIsDisplayed()
    }

    @Test
    fun theDebugSwitchKnowsThreeWays() {
        assertEquals(PreviewPath.SURFACE, PreviewPath.parse("Surface"))
        assertEquals(PreviewPath.BITMAP, PreviewPath.parse("bitmap"))
        assertEquals(PreviewPath.AUTO, PreviewPath.parse("auto"))
        assertEquals(PreviewPath.AUTO, PreviewPath.parse(null))
        assertEquals(PreviewPath.AUTO, PreviewPath.parse("nonsense"))
    }
}
