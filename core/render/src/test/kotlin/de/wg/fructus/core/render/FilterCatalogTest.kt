// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** The filter files, the numbers made of them (against bench/filtermap.py) and the types of the uniforms. */
class FilterCatalogTest {
    private val shaders = File("src/main/assets/shader")
    private val tables = SliderTables(File(shaders, "sliders.json").readText())
    private val catalog = FilterCatalog({ name -> File(shaders, name).takeIf { it.isFile }?.readText() }, tables.noiseMargin)
    private val analysisEdge = (((MiniJson.parse(File(shaders, "chain.json").readText()) as Map<*, *>)["analysis"] as Map<*, *>)["size"] as Number).toInt()

    private fun analysisOf(source: PixelSize): PixelSize {
        val scale = minOf(1.0, analysisEdge.toDouble() / maxOf(source.width, source.height))
        return PixelSize(maxOf(1, Math.rint(source.width * scale).toInt()), maxOf(1, Math.rint(source.height * scale).toInt()))
    }

    @Test
    fun theFilesAreExactlytheKeysInTheOrderOfTheStrip() {
        val files = File(shaders, "looks").listFiles { f -> f.extension == "json" }!!.map { it.nameWithoutExtension }.toSet()
        assertEquals(FilterKeys.ALL.toSet(), files)
        val numbers = FilterKeys.ALL.map { key ->
            val d = MiniJson.parse(File(shaders, "looks/$key.json").readText()) as Map<*, *>
            assertEquals(key, d["id"])
            (d["number"] as Number).toInt()
        }
        assertEquals((1..FilterKeys.ALL.size).toList(), numbers)
    }

    @Test
    fun noFilterRunsNothing() {
        val size = PixelSize(4032, 3024)
        for (p in listOf(FilterParams(), FilterParams("strong", 0), FilterParams("nonsense", 100), FilterParams("../x", 100))) {
            val u = catalog.uniforms(p, size, analysisOf(size))
            assertFalse(p.toString(), u.look || u.gym)
            assertEquals(0, u.margin)
            assertTrue(u.groups.isEmpty())
        }
    }

    @Test
    fun everyKeyRunsItsOwnPasses() {
        val size = PixelSize(2048, 1536)
        for (key in FilterKeys.ALL) {
            val u = catalog.uniforms(FilterParams(key, 100), size, analysisOf(size))
            assertEquals(key, key == "athletic", u.gym)
            assertEquals(key, key != "athletic" && key != "bright", u.look)
        }
    }

    @Test
    fun strengthBlendsALook() {
        val size = PixelSize(4032, 3024)
        val half = catalog.uniforms(FilterParams("sunny", 50), size, analysisOf(size)).groups.getValue("look")
        assertEquals(0.5f, half["u_blend"] as Float, 0f)
        assertEquals(33, (half["u_tone"] as FloatArray).size)
    }

    @Test
    fun theBodyFilterReadsMoreAroundATileThanNoiseReduction() {
        val big = PixelSize(4032, 3024)
        assertEquals(tables.noiseMargin + 3 + 1, catalog.uniforms(FilterParams("athletic"), big, analysisOf(big)).margin)
        val preview = PixelSize(2048, 1536)
        assertEquals(tables.noiseMargin + 2 + 1, catalog.uniforms(FilterParams("athletic"), preview, analysisOf(preview)).margin)
    }

    @Test
    fun theNumbersAreThoseOfTheBenchTwin() {
        val check = ((MiniJson.parse(File("../../bench/reference/filter-check.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }
        assertTrue(check.size >= 6)
        for (c in check) {
            val source = (c["source"] as List<*>).map { (it as Number).toInt() }.let { PixelSize(it[0], it[1]) }
            val analysis = (c["analysis"] as List<*>).map { (it as Number).toInt() }.let { PixelSize(it[0], it[1]) }
            assertEquals(analysis, analysisOf(source))
            val u = catalog.uniforms(FilterParams(c["key"] as String, (c["strength"] as Number).toInt()), source, analysis)
            val label = "${c["key"]} ${c["strength"]}"
            assertEquals(label, c["look"], u.look)
            assertEquals(label, c["gym"], u.gym)
            assertEquals(label, (c["margin"] as Number).toInt(), u.margin)
            val expected = c["groups"] as Map<*, *>
            assertEquals(label, expected.keys, u.groups.keys)
            for ((group, values) in expected) {
                val mine = u.groups.getValue(group as String)
                assertEquals("$label $group", (values as Map<*, *>).keys, mine.keys)
                for ((name, v) in values) {
                    val want = (v as List<*>).map { (it as Number).toDouble() }
                    val got = when (val m = mine.getValue(name as String)) {
                        is FloatArray -> m.map { it.toDouble() }
                        is Float -> listOf(m.toDouble())
                        is Int -> listOf(m.toDouble())
                        else -> error("$name: ${m::class}")
                    }
                    assertEquals("$label $group.$name", want.size, got.size)
                    for (i in want.indices) assertTrue("$label $group.$name[$i]: ${got[i]} vs ${want[i]}", abs(got[i] - want[i]) <= 1e-6 * maxOf(1.0, abs(want[i])))
                }
            }
        }
    }

    /** The groups that `chain.json` names and the fragments of the passes that take each. */
    private fun groupFragments(): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        for (line in File(shaders, "chain.json").readLines().filter { "\"group\"" in it && "\"fragment\"" in it }) {
            val fragment = Regex("\"fragment\":\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
            val group = Regex("\"group\":\\s*\"([^\"]+)\"").find(line)!!.groupValues[1]
            out.getOrPut(group) { HashSet() } += fragment
        }
        return out
    }

    /** A uniform of the filter groups has the type its shaders declare: a Float, an Int, a vec2, a vec3 or an array. */
    @Test
    fun everyUniformHasTheDeclaredType() {
        val fragments = groupFragments()
        val declaration = Regex("""(?m)^\s*uniform\s+(?:(?:highp|mediump|lowp)\s+)?(\w+)\s+(\w+)\s*(?:\[(\d+)])?\s*;""")
        for (key in listOf("strong", "athletic")) {
            val size = PixelSize(4032, 3024)
            val u = catalog.uniforms(FilterParams(key, 70), size, analysisOf(size))
            for ((group, values) in u.groups) {
                val users = fragments.getValue(group)
                for ((name, value) in values) {
                    var declared = false
                    for (fragment in users) {
                        val m = declaration.findAll(File(shaders, fragment).readText()).firstOrNull { it.groupValues[2] == name } ?: continue
                        declared = true
                        val type = m.groupValues[1]
                        val count = m.groupValues[3].toIntOrNull()
                        val ok = when (value) {
                            is Float -> type == "float" && count == null
                            is Int -> type == "int" && count == null
                            is FloatArray -> when {
                                count != null -> type == "float" && count == value.size
                                else -> (type == "vec2" && value.size == 2) || (type == "vec3" && value.size == 3)
                            }
                            else -> false
                        }
                        assertTrue("$group.$name is ${value::class.simpleName}${(value as? FloatArray)?.size ?: ""} but $fragment declares $type${count ?: ""}", ok)
                    }
                    assertTrue("$group.$name is declared by none of $users", declared)
                }
            }
        }
    }
}
