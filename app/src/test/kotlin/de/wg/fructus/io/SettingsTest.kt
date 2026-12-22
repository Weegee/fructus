// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.ui.AutoStyle
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theStyleIsRichUntilChosenAndThenRead() {
        assertEquals(AutoStyle.RICH, Settings(context).autoStyle)
        for (style in AutoStyle.entries) {
            Settings(context).autoStyle = style
            assertEquals(style, Settings(context).autoStyle)
        }
    }

    /** A name a later or an earlier version stored does not break anything. */
    @Test
    fun anUnknownNameCountsAsNotChosen() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("auto_style", "vivid").commit()
        assertEquals(AutoStyle.RICH, Settings(context).autoStyle)
    }
}
