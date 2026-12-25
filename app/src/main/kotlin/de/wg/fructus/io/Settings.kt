// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.io.CopyFolder

/** What the person chose for the app as a whole: where copies go and how each export starts. */
data class Preferences(
    val folder: CopyFolder = CopyFolder.DEFAULT,
    val quality: ExportQuality = ExportQuality.Optimal,
    val removeLocation: Boolean = false,
) {
    /** What "Format and size" shows for a photo until the person changes it there. */
    val exportOptions: ExportOptions get() = ExportOptions(quality = quality, removeLocation = removeLocation)
}

/** [Preferences] across starts. A value this version cannot read counts as not chosen. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): Preferences = Preferences(
        folder = CopyFolder.ofKey(read { getString(FOLDER, null) }, read { getString(FOLDER_NAME, null) }),
        // 0 stands for Optimal.
        quality = read { getInt(QUALITY, 0) }?.takeIf { it in 1..100 }?.let { ExportQuality.Level(it) } ?: ExportQuality.Optimal,
        removeLocation = read { getBoolean(REMOVE_LOCATION, false) } ?: false,
    )

    fun save(next: Preferences) = prefs.edit {
        // The Auto style of version 0.5.
        remove("auto_style")
        val folder = next.folder
        putString(FOLDER, folder.key)
        if (folder is CopyFolder.Picked) putString(FOLDER_NAME, folder.path) else remove(FOLDER_NAME)
        putInt(QUALITY, (next.quality as? ExportQuality.Level)?.value ?: 0)
        putBoolean(REMOVE_LOCATION, next.removeLocation)
    }

    private fun <T> read(get: SharedPreferences.() -> T): T? = try {
        prefs.get()
    } catch (e: ClassCastException) {
        null
    }

    private companion object {
        const val FOLDER = "copy_folder"
        const val FOLDER_NAME = "copy_folder_name"

        /** The key of version 0.6, which knew one value beside Optimal. */
        const val QUALITY = "smaller_quality"
        const val REMOVE_LOCATION = "remove_location"
    }
}
