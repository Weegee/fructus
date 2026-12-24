// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The sliders a filter computes, against bench/automap.py: the recorded measure images of KEY-check.json. */
class FilterModelTest {
    private val slidersJson = File("src/main/assets/shader/sliders.json").readText()

    private fun check(key: String) = MiniJson.parse(File("../../bench/reference/$key-check.json").readText()) as Map<*, *>
    private fun cases(key: String) = (check(key)["cases"] as List<*>).map { it as Map<*, *> }

    private fun file(key: String) = File("src/main/assets/shader/looks/$key.json").readText()

    private fun ints(m: Any?): Map<String, Int> = (m as Map<*, *>).entries.associate { (k, v) -> k as String to (v as Number).toInt() }

    private fun image(call: Map<*, *>) = MeasureImage(
        (call["width"] as Number).toInt(), (call["height"] as Number).toInt(),
        (call["rgba"] as List<*>).let { v -> FloatArray(v.size) { (v[it] as Number).toFloat() } },
    )

    /** [FilterKeys.COMPUTED] names the filters with a model, so that each of them takes the place of Auto. */
    @Test
    fun theComputingFiltersAreThoseWithAModel() {
        assertEquals(FilterKeys.COMPUTED, FilterKeys.ALL.filter { FilterModel.of(file(it), slidersJson) != null }.toSet())
        for (key in FilterKeys.COMPUTED) assertEquals(key, check(key)["filter"])
    }

    /** Bright at full strength is what the Auto style Bright was: its model is the block `c` of auto.json. */
    @Test
    fun brightIsTheMethodCOfAuto() {
        val autoJson = File("src/main/assets/shader/auto.json").readText()
        val c = (MiniJson.parse(autoJson) as Map<*, *>)["c"] as Map<*, *>
        val model = (MiniJson.parse(file("bright")) as Map<*, *>)["model"] as Map<*, *>
        assertEquals(c + ("method" to "c"), model)
        val auto = AutoAdjust(autoJson, slidersJson, "c")
        val bright = FilterModel.of(file("bright"), slidersJson)!!
        for (case in cases("bright")) {
            val images = (case["calls"] as List<*>).map { it as Map<*, *> }.associate { ints(it["sliders"]) to image(it) }
            val primaries = if (case["primaries"] == "p3") Primaries.DISPLAY_P3 else Primaries.SRGB
            // The style knew the exposure bias and the gain map of a photo; the method reads neither.
            val input = AutoInput(emptyMap(), primaries, exposureBiasEv = -1.0, gainMap = true)
            val style = auto.compute(input) { sliders: Map<String, Int> -> images.getValue(sliders) }
            assertEquals("${case["name"]}", style.values, bright.compute(primaries) { images.getValue(it) }.values)
        }
    }

    @Test
    fun everyCaseGivesTheValuesOfThePythonTwin() {
        for (key in FilterKeys.COMPUTED) replay(key)
    }

    private fun replay(key: String) {
        val model = FilterModel.of(file(key), slidersJson)!!
        val cases = cases(key)
        assertEquals(8, cases.size)
        for (case in cases) {
            val name = "$key: ${case["name"]}"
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
            for ((slider, v) in case["raw"] as Map<*, *>) {
                assertEquals("$name: $slider", (v as Number).toDouble(), result.raw.getValue(slider as String), 1e-9)
            }
        }
    }

    /** A check of the file itself: a filter that computed nothing would make the comparison above empty. */
    @Test
    fun theCasesSetSliders() {
        for (key in FilterKeys.COMPUTED) assertTrue(key, cases(key).all { case -> ints(case["values"]).values.any { it != 0 } })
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
