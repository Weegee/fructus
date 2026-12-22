// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.Context
import androidx.core.content.edit
import de.wg.fructus.ui.AutoStyle
import java.util.Locale

/** What the person chose for the app as a whole, the same for every photo. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Stored by name; a name this version does not know counts as not chosen. */
    var autoStyle: AutoStyle
        get() {
            val stored = prefs.getString(AUTO_STYLE, null)
            return AutoStyle.entries.firstOrNull { it.key == stored } ?: AutoStyle.DEFAULT
        }
        set(value) = prefs.edit { putString(AUTO_STYLE, value.key) }

    private val AutoStyle.key: String get() = name.lowercase(Locale.ROOT)

    private companion object {
        const val AUTO_STYLE = "auto_style"
    }
}
