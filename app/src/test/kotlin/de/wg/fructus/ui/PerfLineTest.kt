// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class PerfLineTest {
    @Test
    fun decimalPointOnAGermanPhone() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("surface render=107.4 ms passes drawn=4", perfLine("surface render=%.1f ms passes drawn=%d", 107.4, 4))
        } finally {
            Locale.setDefault(before)
        }
    }
}
