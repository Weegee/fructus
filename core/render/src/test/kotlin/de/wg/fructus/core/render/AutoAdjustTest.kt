// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Auto in Kotlin against bench/automap.py: the recorded measure images of auto-check.json, replayed. */
class AutoAdjustTest {
    private val autoJson = File("src/main/assets/shader/auto.json").readText()
    private val slidersJson = File("src/main/assets/shader/sliders.json").readText()
    private val autos = listOf("a", "c").associateWith { AutoAdjust(autoJson, slidersJson, it) }
    private val check = MiniJson.parse(File("../../bench/reference/auto-check.json").readText()) as Map<*, *>
    private val cases = (check["cases"] as List<*>).map { it as Map<*, *> }

    private fun auto(case: Map<*, *>) = autos.getValue(case["method"] as String)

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
        assertEquals(16, cases.size)
        for (method in autos.keys) assertEquals(method, 8, cases.count { it["method"] == method })
    }

    @Test
    fun everyCaseGivesTheValuesOfThePythonTwin() {
        for (case in cases) {
            val name = "${case["method"]}: ${case["name"]}"
            val (measure, left) = replay(case)
            val result = auto(case).compute(input(case), measure)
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
            assertEquals(auto(case).sliders, auto(case).compute(input(case), measure).values.keys.toList())
        }
    }

    @Test
    fun aSecondAutoChangesNothing() {
        for (case in cases) {
            val (measure, _) = replay(case)
            val first = auto(case).compute(input(case), measure).values
            // The first request of the second run has W at 0 again, so the recorded images fit it as well.
            val (again, _) = replay(case)
            val second = auto(case).compute(input(case, ints(case["current"]) + first), again).values
            assertEquals(case["name"] as String, first, second)
            assertFalse("vignette" in first)
        }
    }

    @Test
    fun methodCLeavesExposureAtZero() {
        for (case in cases.filter { it["method"] == "c" }) {
            val (measure, _) = replay(case)
            val values = auto(case).compute(input(case, ints(case["current"]) + ("exposure" to 40)), measure).values
            assertEquals(case["name"] as String, 0, values["exposure"])
        }
    }

    @Test
    fun methodCShrinksOnlyAResultBrighterThanTheBrightOriginal() {
        fun flat(level: Float) = { sliders: Map<String, Int> ->
            MeasureImage(8, 8, FloatArray(8 * 8 * 4) { if (sliders.isEmpty()) 0.955f else level })
        }
        val input = AutoInput(emptyMap(), Primaries.SRGB, 0.0, false)
        val auto = autos.getValue("c")
        fun total(level: Float) = auto.compute(input, flat(level)).values.values.sumOf { abs(it) }
        assertTrue(total(0.97f) < total(0.95f))
    }

    /**
     * auto.json with a block `rich` of the test's own making: block `c` with [recipe] in place of its own, so that no
     * test hangs on the numbers the shipped `rich` block holds.
     */
    private fun withRich(recipe: String? = null): String {
        val root = autoJson.substringBefore("\n  \"rich\": {").trimEnd().removeSuffix(",").removeSuffix("\n}")
        var block = root.substring(root.indexOf("\n  \"c\": {")).replaceFirst("\"c\"", "\"rich\"")
        if (recipe != null) block = block.replace(Regex("\"recipe\": \\{[^}]*\\}"), "\"recipe\": $recipe")
        return "$root,$block\n}\n"
    }

    /** A flat mid grey that stays as it is: no rule of the highlight limit ever shrinks anything on it. */
    private val grey: (Map<String, Int>) -> MeasureImage = { MeasureImage(8, 8, FloatArray(8 * 8 * 4) { 0.2f }) }

    private val plain = AutoInput(emptyMap(), Primaries.SRGB, 0.0, false)

    @Test
    fun theShippedFileHasTheBlockOfRich() {
        val rich = AutoAdjust(autoJson, slidersJson, "rich")
        assertEquals(rich.sliders, rich.compute(plain, grey).values.keys.toList())
    }

    /** Warmth and Tint are not scaled by a strength, so their values are those of the recipe. */
    @Test
    fun richComputesFromItsOwnBlock() {
        val json = withRich("{\"warmth\": 7.0, \"tint\": 9.0}")
        val rich = AutoAdjust(json, slidersJson, "rich").compute(plain, grey).values
        assertEquals(7, rich["warmth"])
        assertEquals(9, rich["tint"])
        assertEquals(0, rich["brilliance"])
        val bright = AutoAdjust(json, slidersJson, "c").compute(plain, grey).values
        assertEquals(AutoAdjust(autoJson, slidersJson, "c").compute(plain, grey).values, bright)
    }

    /** With the numbers of `c` in its block, Rich gives what C gives, also where the highlight limit takes over. */
    @Test
    fun richFollowsTheRulesOfC() {
        val json = withRich()
        val rich = AutoAdjust(json, slidersJson, "rich")
        val bright = AutoAdjust(json, slidersJson, "c")
        for (level in listOf(0.2f, 0.95f, 0.97f)) {
            val measure = { sliders: Map<String, Int> ->
                MeasureImage(8, 8, FloatArray(8 * 8 * 4) { if (sliders.isEmpty()) 0.955f else level })
            }
            assertEquals("level $level", bright.compute(plain, measure).raw, rich.compute(plain, measure).raw)
        }
    }

    @Test
    fun anUnknownMethodIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { AutoAdjust(autoJson, slidersJson, "b") }
    }
}
