// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MiniJsonTest {
    @Test
    fun readsObjectsArraysNumbersStringsAndLiterals() {
        val v = MiniJson.parse(""" {"a": [1, -2.5e1, 0.0], "b": {"c": "x\"yA"}, "d": true, "e": null, "f": []} """) as Map<*, *>
        assertEquals(listOf(1.0, -25.0, 0.0), v["a"])
        assertEquals("x\"yA", (v["b"] as Map<*, *>)["c"])
        assertEquals(true, v["d"])
        assertNull(v["e"])
        assertEquals(emptyList<Any?>(), v["f"])
    }

    @Test
    fun refusesMalformedText() {
        assertThrows(IllegalArgumentException::class.java) { MiniJson.parse("{\"a\": 1} x") }
        assertThrows(IllegalStateException::class.java) { MiniJson.parse("{\"a\": ?}") }
    }
}
