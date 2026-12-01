// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Mapping of slider values to shader numbers, checked against the values of bench/slidermap.py. */
class SliderMappingTest {
    private val tables = SliderTables(File("src/main/assets/shader/sliders.json").readText())

    private fun check(): List<Map<*, *>> =
        ((MiniJson.parse(File("../../bench/referenz/mapping-check.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }

    private fun sliders(m: Map<*, *>): PointSliders {
        fun v(key: String) = (m[key] as Number?)?.toInt() ?: 0
        return PointSliders(v("exposure"), v("black_point"), v("brightness"), v("contrast"), v("highlights"), v("shadows"),
            v("saturation"), v("vibrance"), v("warmth"), v("tint"))
    }

    private fun floats(value: Any?): List<Double> = (value as? List<*>)?.flatMap { floats(it) } ?: listOf((value as Number).toDouble())

    private fun summary(u: ToneUniforms): Map<String, List<Double>> {
        fun column(table: FloatArray, slot: Int) = table.indices.filter { it % 4 == slot }.sumOf { table[it].toDouble() }
        fun rowsAt(table: FloatArray, rows: List<Int>, slots: Int) = rows.flatMap { r -> (0 until slots).map { table[r * 4 + it].toDouble() } }
        return mapOf(
            "stages" to listOf(u.stages.toDouble()), "blackPoint" to listOf(u.blackPoint.toDouble()), "ev" to listOf(u.ev.toDouble()),
            "brightness" to listOf(u.brightness.toDouble()), "contrast" to listOf(u.contrast.toDouble()),
            "saturation" to listOf(u.saturation.toDouble()),
            "wbGain" to u.wbGain.map { it.toDouble() }, "vibrance" to u.vibrance.map { it.toDouble() },
            "curveSum" to (0 until 3).map { column(u.curve, it) }, "chromaSum" to (0 until 2).map { column(u.chroma, it) },
            "curveAt" to rowsAt(u.curve, listOf(3, 40, 64, 100, 126), 3),
            "chromaAt" to rowsAt(u.chroma, listOf(2, 10, 16, 24, 30), 2),
            "clipTo" to u.clipTo.map { it.toDouble() },
        )
    }

    @Test
    fun theMappingAgreesWithThePythonTwinInEveryCheckCase() {
        val cases = check()
        assertTrue(cases.size > 60)
        for (case in cases) {
            val primaries = if (case["primaries"] == "p3") Primaries.DISPLAY_P3 else Primaries.SRGB
            val got = summary(tables.uniforms(sliders(case["sliders"] as Map<*, *>), primaries))
            val want = case["uniforms"] as Map<*, *>
            for ((key, values) in got) {
                val expected = floats(want[key])
                assertEquals("${case["sliders"]} $key", expected.size, values.size)
                for (i in values.indices) {
                    assertEquals("${case["sliders"]} $key[$i]", expected[i], values[i], 1e-4 * maxOf(1.0, abs(expected[i])))
                }
            }
        }
    }

    @Test
    fun untouchedSlidersSetNothing() {
        val u = tables.uniforms(PointSliders())
        assertEquals(0, u.stages)
        assertEquals(0f, u.blackPoint, 0f)
        assertEquals(0f, u.ev, 0f)
        assertEquals(1f, u.saturation, 0f)
    }

    @Test
    fun theClosedFormsHaveTheMeasuredScales() {
        val u = tables.uniforms(PointSliders(exposure = 50, blackPoint = -100, contrast = 100, saturation = -50))
        assertEquals(1f, u.ev, 1e-6f) // gain 2^(v/50)
        assertEquals(-0.05f, u.blackPoint, 1e-6f) // b = v/2000
        assertEquals(1.7f, u.contrast, 1e-6f)
        assertEquals(0.5f, u.saturation, 1e-6f)
    }

    @Test
    fun shadowsAbove0IsLocalAndSetsNothing() {
        assertEquals(0, tables.uniforms(PointSliders(shadows = 100)).stages)
        assertTrue(tables.uniforms(PointSliders(shadows = -100)).stages != 0)
    }

    @Test
    fun aDisplayP3SourceClipsInItsOwnPrimaries() {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        assertArrayEquals(identity, tables.uniforms(PointSliders(exposure = 100), Primaries.DISPLAY_P3).clipTo, 0f)
    }

    @Test
    fun theKnotCountsAreThoseOfTheShader() {
        val shader = File("src/main/assets/shader/tone.frag").readText()
        assertTrue(shader.contains("u_curve[${tables.curveKnots}]"))
        assertTrue(shader.contains("u_chroma[${tables.chromaKnots}]"))
    }
}
