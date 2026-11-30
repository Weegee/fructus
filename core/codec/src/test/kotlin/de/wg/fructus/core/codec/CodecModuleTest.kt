// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertEquals
import org.junit.Test

class CodecModuleTest {
    @Test
    fun nameIsStable() {
        assertEquals("core-codec", CodecModule.NAME)
    }
}
