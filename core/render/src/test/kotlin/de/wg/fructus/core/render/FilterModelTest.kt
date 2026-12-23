// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The sliders a filter computes, against bench/automap.py: the recorded measure images of athletic-check.json. */
class FilterModelTest {
    private val slidersJson = File("src/main/assets/shader/sliders.json").readText()
    private val check = MiniJson.parse(File("../../bench/reference/athletic-check.json").readText()) as Map<*, *>
    private val cases = (check["cases"] as List<*>).map { it as Map<*, *> }

    private fun file(key: String) = File("src/main/assets/shader/looks/$key.json").readText()

    private fun ints(m: Any?): Map<String, Int> = (m as Map<*, *>).entries.associate { (k, v) -> k as String to (v as Number).toInt() }

    private fun image(call: Map<*, *>) = MeasureImage(
        (call["width"] as Number).toInt(), (call["height"] as Number).toInt(),
        (call["rgba"] as List<*>).let { v -> FloatArray(v.size) { (v[it] as Number).toFloat() } },
    )

    @Test
    fun onlyAthleticHasAModel() {
        for (key in FilterKeys.ALL.filter { it != "athletic" }) assertNull(key, FilterModel.of(file(key), slidersJson))
        assertEquals("athletic", check["filter"])
    }

    @Test
    fun everyCaseGivesTheValuesOfThePythonTwin() {
        val model = FilterModel.of(file("athletic"), slidersJson)!!
        assertEquals(8, cases.size)
        for (case in cases) {
            val name = case["name"] as String
            val calls = (case["calls"] as List<*>).map { it as Map<*, *> }
            var next = 0
            val primaries = if (case["primaries"] == "p3") Primaries.DISPLAY_P3 else Primaries.SRGB
            val result = model.compute(primaries) { sliders ->
                val call = calls[next++]
                assertEquals("$name: request ${next - 1}", ints(call["sliders"]), sliders)
                image(call)
            }
            assertEquals("$name: measures left over", calls.size, next)
            assertEquals(name, ints(case["values"]), result.values)
            assertEquals(name, model.sliders, result.values.keys.toList())
            for ((key, v) in case["raw"] as Map<*, *>) {
                assertEquals("$name: $key", (v as Number).toDouble(), result.raw.getValue(key as String), 1e-9)
            }
        }
    }

    /** A check of the file itself: a filter that computed nothing would make the comparison above empty. */
    @Test
    fun theCasesSetSliders() {
        assertTrue(cases.all { case -> ints(case["values"]).values.any { it != 0 } })
    }

    @Test
    fun aValueIsScaledByTheStrengthAndRoundedUpAtTheHalf() {
        assertEquals(31, FilterModel.scaled(31, 100))
        assertEquals(0, FilterModel.scaled(31, 0))
        assertEquals(3, FilterModel.scaled(5, 50))
        assertEquals(-2, FilterModel.scaled(-5, 50))
        assertEquals(32, FilterModel.scaled(45, 70))
    }
}
