// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** Auto in Kotlin against bench/automap.py: the recorded measure images of auto-check.json, replayed. */
class AutoAdjustTest {
    private val autoJson = File("src/main/assets/shader/auto.json").readText()
    private val auto = AutoAdjust(autoJson, File("src/main/assets/shader/sliders.json").readText())
    private val check = MiniJson.parse(File("../../bench/reference/auto-check.json").readText()) as Map<*, *>
    private val cases = (check["cases"] as List<*>).map { it as Map<*, *> }

    private fun ints(m: Any?): Map<String, Int> = (m as Map<*, *>).entries.associate { (k, v) -> k as String to (v as Number).toInt() }

    private fun image(call: Map<*, *>): MeasureImage {
        val values = call["rgba"] as List<*>
        return MeasureImage((call["width"] as Number).toInt(), (call["height"] as Number).toInt(),
            FloatArray(values.size) { (values[it] as Number).toDouble().toFloat() })
    }

    private fun input(case: Map<*, *>, current: Map<String, Int> = ints(case["current"])) = AutoInput(
        current = current,
        primaries = if (case["primaries"] == "p3") Primaries.DISPLAY_P3 else Primaries.SRGB,
        exposureBiasEv = (case["exposureBiasEv"] as Number).toDouble(),
        gainMap = case["gainMap"] as Boolean,
    )

    /** A measure that hands out the recorded images in order and checks the requested values. */
    private fun replay(case: Map<*, *>): Pair<(Map<String, Int>) -> MeasureImage, () -> Int> {
        val calls = (case["calls"] as List<*>).map { it as Map<*, *> }
        var next = 0
        val measure = { sliders: Map<String, Int> ->
            val call = calls[next++]
            assertEquals("${case["name"]}: request ${next - 1}", ints(call["sliders"]), sliders)
            image(call)
        }
        return measure to { calls.size - next }
    }

    @Test
    fun theMethodIsTheSameInBothFiles() {
        assertEquals((MiniJson.parse(autoJson) as Map<*, *>)["method"], check["method"])
        assertEquals(8, cases.size)
    }

    @Test
    fun everyCaseGivesTheValuesOfThePythonTwin() {
        for (case in cases) {
            val name = case["name"] as String
            val (measure, left) = replay(case)
            val result = auto.compute(input(case), measure)
            assertEquals("$name: measures left over", 0, left())
            assertEquals(name, ints(case["values"]), result.values)
            for ((key, v) in case["raw"] as Map<*, *>) {
                assertEquals("$name: $key", (v as Number).toDouble(), result.raw.getValue(key as String), 1e-9)
            }
        }
    }

    @Test
    fun theResultHoldsExactlyTheSlidersOfW() {
        for (case in cases) {
            val (measure, _) = replay(case)
            assertEquals(auto.sliders, auto.compute(input(case), measure).values.keys.toList())
        }
    }

    @Test
    fun aSecondAutoChangesNothing() {
        for (case in cases) {
            val (measure, _) = replay(case)
            val first = auto.compute(input(case), measure).values
            // The first request of the second run has W at 0 again, so the recorded images fit it as well.
            val (again, _) = replay(case)
            val second = auto.compute(input(case, ints(case["current"]) + first), again).values
            assertEquals(case["name"] as String, first, second)
            assertFalse("vignette" in first)
        }
    }
}
