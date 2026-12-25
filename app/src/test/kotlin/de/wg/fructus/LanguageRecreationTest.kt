// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.app.LocaleManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.io.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** A new language recreates the activity: the open photo, its edit and the settings page stay. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LanguageRecreationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun theOpenPhotoAndTheSettingsPageSurviveANewLanguage() {
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val uri = Uri.parse("content://de.wg.fructus.test/photo.png")
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(png))
        val start = Intent(app, MainActivity::class.java).putExtra("de.wg.fructus.extra.NO_TOUR", true)
        ActivityScenario.launch<MainActivity>(start).use { scenario ->
            lateinit var model: EditorViewModel
            scenario.onActivity {
                model = ViewModelProvider(it)[EditorViewModel::class.java]
                model.open(uri)
            }
            waitFor("the photo") { model.original != null }
            scenario.onActivity {
                model.controller.step(Adjustment.CONTRAST, 5)
                model.openSettings()
                AppLanguage.choose(it, "de")
            }
            scenario.recreate()
            scenario.onActivity {
                val again = ViewModelProvider(it)[EditorViewModel::class.java]
                assertEquals(model, again)
                assertEquals(Screen.EDITOR, again.screen)
                assertEquals(true, again.settingsOpen)
                assertEquals(5, again.controller.live[Adjustment.CONTRAST])
                assertEquals("de", it.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags())
                assertEquals("de", AppLanguage.chosen(it))
            }
        }
    }
}
