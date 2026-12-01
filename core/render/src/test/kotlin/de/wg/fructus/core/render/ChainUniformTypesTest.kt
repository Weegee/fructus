// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `GlesRenderer` sets the fixed uniforms of a pass by the type of the JSON number in `chain.json` (5 is an
 * int, 5.0 a float), so each literal has to match the type its shader declares. A mismatch is a GL error that
 * is ignored and leaves the uniform at 0.
 */
class ChainUniformTypesTest {
    private val shaders = File("src/main/assets/shader")

    /** The fixed uniforms of every pass of `chain.json` as (fragment, name, literal), read from the raw text. */
    private fun fixedUniforms(): List<Triple<String, String, String>> {
        val text = File(shaders, "chain.json").readText()
        val out = mutableListOf<Triple<String, String, String>>()
        // One pass per line: {"name": ..., "fragment": "x.frag", ..., "uniforms": {"u_a": 1, "u_b": 0.5}, ...}
        for (line in text.lines().filter { "\"uniforms\"" in it && "\"fragment\"" in it }) {
            val fragment = Regex("\"fragment\":\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
            val body = Regex("\"uniforms\":\\s*\\{([^}]*)\\}").find(line)!!.groupValues[1]
            for (m in Regex("\"(\\w+)\":\\s*(-?[0-9][0-9.eE+-]*)").findAll(body)) out += Triple(fragment, m.groupValues[1], m.groupValues[2])
        }
        return out
    }

    @Test
    fun fixedUniformsMatchTheDeclaredType() {
        val uniforms = fixedUniforms()
        assertTrue("no uniforms found in chain.json", uniforms.size > 10)
        for ((fragment, name, literal) in uniforms) {
            val source = File(shaders, fragment).readText()
            val declared = Regex("""(?m)^\s*uniform\s+(?:(?:highp|mediump|lowp)\s+)?(int|float)\s+$name\s*[;\[]""").find(source)
            assertNotNull("$fragment declares no int or float uniform $name", declared)
            assertEquals("$name is $literal in chain.json but ${declared!!.groupValues[1]} in $fragment",
                typeOf(literal), declared.groupValues[1])
        }
    }

    @Test
    fun aLiteralWithPointOrExponentIsAFloat() {
        assertEquals("int", typeOf("5"))
        assertEquals("float", typeOf("5.0"))
        assertEquals("float", typeOf("0.05"))
        assertEquals("float", typeOf("1e-3"))
    }

    private fun typeOf(literal: String) = if (literal.any { it == '.' || it == 'e' || it == 'E' }) "float" else "int"
}
