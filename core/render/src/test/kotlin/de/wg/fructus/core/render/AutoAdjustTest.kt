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
    private val autos = listOf("a", "c", "rich").associateWith { AutoAdjust(autoJson, slidersJson, it) }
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
        assertEquals(24, cases.size)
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

    /** auto.json with a block `rich` of the test's own making, so that no test hangs on the shipped numbers. */
    private fun withRich(models: String): String {
        val root = autoJson.substringBefore("\n  \"rich\": {").trimEnd().removeSuffix(",").removeSuffix("\n}")
        val features = "\"features\": {\"mean\": [50.0, 50.0, 50.0], \"std\": [10.0, 10.0, 10.0]}"
        val protect = "\"protect\": {\"clipCode\": 250, \"maxClipIncrease\": 0.002, \"p99Limit\": 0.9468}"
        return "$root,\n  \"rich\": {\"sliders\": [\"exposure\", \"warmth\", \"tint\"], $protect, $features, \"models\": $models}\n}\n"
    }

    /** A flat mid grey that stays as it is: no rule of the highlight limit ever shrinks anything on it. */
    private val grey: (Map<String, Int>) -> MeasureImage = { MeasureImage(8, 8, FloatArray(8 * 8 * 4) { 0.2f }) }

    private val plain = AutoInput(emptyMap(), Primaries.SRGB, 0.0, false)

    @Test
    fun theShippedFileHasTheBlockOfRich() {
        val rich = AutoAdjust(autoJson, slidersJson, "rich")
        assertEquals(rich.sliders, rich.compute(plain, grey).values.keys.toList())
    }

    /** The grey has L* 51.8 at every percentile, 0.184 above the mean in units of std: 6.5 + 3 * 10 * 0.184 is 12.0. */
    @Test
    fun richComputesEachSliderFromItsOwnModel() {
        val json = withRich(
            "{\"warmth\": {\"weights\": [10.0, 10.0, 10.0], \"intercept\": 6.5, \"range\": [-5, 40]}, " +
                "\"exposure\": {\"weights\": [0.0, 0.0, 0.0], \"intercept\": 30.0, \"range\": [-9, 9]}}",
        )
        val rich = AutoAdjust(json, slidersJson, "rich").compute(plain, grey).values
        assertEquals(12, rich["warmth"])
        assertEquals("held to its range", 9, rich["exposure"])
        assertEquals("without a model", 0, rich["tint"])
        val bright = AutoAdjust(json, slidersJson, "c").compute(plain, grey).values
        assertEquals(AutoAdjust(autoJson, slidersJson, "c").compute(plain, grey).values, bright)
    }

    /** The highlight limit of C holds for Rich too, for a raised Exposure as for any other value. */
    @Test
    fun richShrinksOnlyAResultBrighterThanTheBrightOriginal() {
        val json = withRich("{\"exposure\": {\"weights\": [0.0, 0.0, 0.0], \"intercept\": 40.0, \"range\": [0, 50]}}")
        val rich = AutoAdjust(json, slidersJson, "rich")
        fun exposure(level: Float) = rich.compute(plain) { sliders: Map<String, Int> ->
            MeasureImage(8, 8, FloatArray(8 * 8 * 4) { if (sliders.isEmpty()) 0.955f else level })
        }.values.getValue("exposure")
        assertEquals(40, exposure(0.95f))
        assertTrue(exposure(0.97f) < 40)
    }

    /** With lightFirst the limit takes back Exposure and leaves Warmth, as long as less light is enough. */
    @Test
    fun richTakesBackLightBeforeColour() {
        val models = "{\"exposure\": {\"weights\": [0.0, 0.0, 0.0], \"intercept\": 40.0, \"range\": [0, 50]}, " +
            "\"warmth\": {\"weights\": [0.0, 0.0, 0.0], \"intercept\": 20.0, \"range\": [0, 50]}}"
        fun values(json: String, enough: Int) = AutoAdjust(json, slidersJson, "rich").compute(plain) { sliders: Map<String, Int> ->
            MeasureImage(8, 8, FloatArray(8 * 8 * 4) { if ((sliders["exposure"] ?: 0) > enough) 0.97f else 0.9f })
        }.values
        val plainLimit = withRich(models)
        val lightFirst = plainLimit.replace("\"p99Limit\": 0.9468}, \"features\"", "\"p99Limit\": 0.9468, \"lightFirst\": 4}, \"features\"")
        assertEquals(mapOf("exposure" to 20, "warmth" to 10, "tint" to 0), values(plainLimit, 25))
        assertEquals(mapOf("exposure" to 20, "warmth" to 20, "tint" to 0), values(lightFirst, 25))
        assertEquals("the colour follows in round 5", 14, values(lightFirst, 8)["warmth"])
    }

    @Test
    fun anUnknownMethodIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { AutoAdjust(autoJson, slidersJson, "b") }
    }
}
