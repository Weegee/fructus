// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import de.wg.fructus.R

/** The two looks Auto can give a photo, in the order they are offered; [method] names the block of `shader/auto.json`. */
enum class AutoStyle(val method: String, @param:StringRes val title: Int, @param:StringRes val line: Int) {
    BRIGHT("c", R.string.auto_style_bright, R.string.auto_style_bright_line),
    RICH("rich", R.string.auto_style_rich, R.string.auto_style_rich_line),
    ;

    companion object {
        /** What Auto uses until the person chooses. */
        val DEFAULT = RICH
    }
}

/** The tint of the chosen option, in the menu on Auto and on the settings page. */
internal fun Modifier.chosen(on: Boolean, primary: Color): Modifier = if (on) background(primary.copy(alpha = 0.12f)) else this
