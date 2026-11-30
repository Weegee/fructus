// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Test

class EditModuleTest {
    @Test
    fun nameIsStable() {
        assertEquals("core-edit", EditModule.NAME)
    }
}
