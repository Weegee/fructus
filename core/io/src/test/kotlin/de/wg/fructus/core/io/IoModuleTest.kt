// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import org.junit.Assert.assertEquals
import org.junit.Test

class IoModuleTest {
    @Test
    fun nameIsStable() {
        assertEquals("core-io", IoModule.NAME)
    }
}
