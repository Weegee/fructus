// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.io.TrimPlan
import de.wg.fructus.core.render.FilterKeys
import de.wg.fructus.ui.Area
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** The filter strip after the app was left; the GPU is replaced by empty tiles. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilterTilesReturnTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun turn() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            turn()
        }
    }

    /** Leaving the app drops the tiles; coming back to the open filter area must bring them again. */
    @Test
    fun theFilterTilesComeBackAfterTheAppWasHidden() {
        val model = EditorViewModel(app, SavedStateHandle())
        model.renderThumbnail = { _, _, _ -> Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888) }
        model.computeFilterValues = { _, _ -> emptyMap() }
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val uri = Uri.parse("content://de.wg.fructus.test/photo.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png))
        model.open(uri)
        waitFor("the photo") { model.original != null }
        model.controller.selectArea(Area.FILTER)
        fun complete() = model.filterThumbnails.value.keys == FilterKeys.ALL.toSet()
        waitFor("the tiles") { complete() }
        model.onTrimMemory(TrimPlan.UI_HIDDEN)
        assertTrue(model.filterThumbnails.value.isEmpty())
        repeat(10) { turn() }
        assertTrue("nothing is drawn while the app is hidden", model.filterThumbnails.value.isEmpty())
        model.restoreAfterTrim()
        waitFor("the tiles again") { complete() }
    }
}
