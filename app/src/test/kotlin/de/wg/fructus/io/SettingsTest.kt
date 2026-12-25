// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.io.CopyFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Test
    fun withoutAChoiceAnExportIsWhatItWasBefore() {
        val preferences = Settings(context).load()
        assertEquals(Preferences(CopyFolder.Fructus, ExportQuality.Optimal, removeLocation = false), preferences)
        assertEquals(ExportOptions(), preferences.exportOptions)
    }

    @Test
    fun everyChoiceIsReadAgain() {
        val picked = CopyFolder.Picked("content://com.android.externalstorage.documents/tree/primary%3ATrips", "Trips")
        for (folder in listOf(CopyFolder.Fructus, CopyFolder.Camera, picked)) for (quality in listOf(ExportQuality.Optimal, ExportQuality.Level(1), ExportQuality.Level(100))) {
            val chosen = Preferences(folder, quality, removeLocation = folder == CopyFolder.Camera)
            Settings(context).save(chosen)
            assertEquals(chosen, Settings(context).load())
        }
    }

    /** What a later or an earlier version stored does not break anything. */
    @Test
    fun anUnreadableValueCountsAsNotChosen() {
        stored.edit().putString("copy_folder", "cloud").putInt("smaller_quality", 700).putString("remove_location", "yes").commit()
        assertEquals(Preferences(), Settings(context).load())
        stored.edit().putInt("copy_folder", 3).putString("smaller_quality", "80").commit()
        assertEquals(Preferences(), Settings(context).load())
    }

    /** Version 0.6 stored "camera" for DCIM/Camera and 0 or the value of "Smaller": both are read as before. */
    @Test
    fun whatVersion06StoredIsStillRead() {
        stored.edit().putString("copy_folder", "camera").putInt("smaller_quality", 60).commit()
        assertEquals(Preferences(CopyFolder.Camera, ExportQuality.Level(60)), Settings(context).load())
        stored.edit().putString("copy_folder", "fructus").putInt("smaller_quality", 0).commit()
        assertEquals(Preferences(), Settings(context).load())
    }

    /** Version 0.5 kept the Auto style; it is ignored and goes with the next choice. */
    @Test
    fun theOldAutoStyleIsIgnored() {
        stored.edit().putString("auto_style", "bright").commit()
        assertEquals(Preferences(), Settings(context).load())
        Settings(context).save(Preferences(removeLocation = true))
        assertFalse("auto_style" in stored.all)
    }
}
