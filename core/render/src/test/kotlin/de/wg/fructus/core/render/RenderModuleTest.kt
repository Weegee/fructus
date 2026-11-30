// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Test

class RenderModuleTest {
    @Test
    fun nameIsStable() {
        assertEquals("core-render", RenderModule.NAME)
    }
}
