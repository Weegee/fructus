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
        ((MiniJson.parse(File("../../bench/reference/mapping-check.json").readText()) as Map<*, *>)["cases"] as List<*>).map { it as Map<*, *> }

    private fun sliders(m: Map<*, *>): PointSliders {
        fun v(key: String) = (m[key] as Number?)?.toInt() ?: 0
        return PointSliders(v("exposure"), v("black_point"), v("brightness"), v("contrast"), v("highlights"), v("shadows"),
            v("saturation"), v("vibrance"), v("warmth"), v("tint"))
    }

    private fun spatialSliders(m: Map<*, *>) = SpatialSliders((m["sharpness"] as Number?)?.toInt() ?: 0, (m["vignette"] as Number?)?.toInt() ?: 0)

    private fun localSliders(m: Map<*, *>): LocalSliders {
        fun v(key: String) = (m[key] as Number?)?.toInt() ?: 0
        return LocalSliders(v("brilliance"), v("definition"), v("noise"))
    }

    private fun floats(value: Any?): List<Double> = when (value) {
        is List<*> -> value.flatMap { floats(it) }
        is Boolean -> listOf(if (value) 1.0 else 0.0)
        else -> listOf((value as Number).toDouble())
    }

    private val analysisEdge = ((((MiniJson.parse(File("src/main/assets/shader/chain.json").readText()) as Map<*, *>)["analysis"]) as Map<*, *>)["size"] as Number).toInt()

    private fun localSummary(l: LocalUniforms): Map<String, List<Double>> {
        val a = l.groups.getValue("local")
        return mapOf(
            "stages" to listOf(l.noise, l.local, l.definition).map { if (it) 1.0 else 0.0 }, "preMargin" to listOf(l.preMargin.toDouble()),
            "noiseK" to l.noiseK.map { it.toDouble() }, "analysis" to listOf(l.analysis.width.toDouble(), l.analysis.height.toDouble()),
            "localA" to (a["u_A"] as FloatArray).map { it.toDouble() }, "localK" to (a["u_K"] as FloatArray).map { it.toDouble() },
            "definitionK" to listOf((l.groups.getValue("definition")["u_K"] as FloatArray)[0].toDouble()),
            "definitionCap" to listOf((l.groups.getValue("definition")["u_detailCap"] as Float).toDouble()),
            "guide" to listOf("guide_local", "guide_definition").map { (l.groups.getValue(it)["u_sigma"] as Float).toDouble() },
        )
    }

    private fun summary(u: ToneUniforms, sp: SpatialUniforms): Map<String, List<Double>> {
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
            "sharpness" to listOf(sp.amount.toDouble(), sp.limit.toDouble(), sp.sigma.toDouble()),
            "vignette" to listOf(sp.vignetteMode.toDouble(), sp.strength.toDouble(), sp.r0.toDouble(), sp.r1.toDouble()),
        )
    }

    @Test
    fun theMappingAgreesWithThePythonTwinInEveryCheckCase() {
        val cases = check()
        assertTrue(cases.size > 60)
        for (case in cases) {
            val primaries = if (case["primaries"] == "p3") Primaries.DISPLAY_P3 else Primaries.SRGB
            val set = case["sliders"] as Map<*, *>
            val got = summary(tables.uniforms(sliders(set), primaries), tables.spatial(spatialSliders(set), PixelSize(4032, 3024)))
            val want = case["uniforms"] as Map<*, *>
            val local = localSummary(tables.local(sliders(set), localSliders(set), PixelSize(4032, 3024), analysisEdge))
            for ((key, values) in local) {
                val expected = floats((want["local"] as Map<*, *>)[key])
                assertEquals("${case["sliders"]} local $key", expected.size, values.size)
                for (i in values.indices) {
                    assertEquals("${case["sliders"]} local $key[$i]", expected[i], values[i], 1e-4 * maxOf(1.0, abs(expected[i])))
                }
            }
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
        val u = tables.uniforms(PointSliders(exposure = 50, blackPoint = -100, contrast = 100, saturation = -50, brightness = -50, vibrance = 50))
        assertEquals(1f, u.ev, 1e-6f) // gain 2^(v/50)
        assertEquals(-0.05f, u.blackPoint, 1e-6f) // b = v/2000
        assertEquals(3.4f, u.contrast, 1e-6f)
        assertEquals(0.5f, u.saturation, 1e-6f)
        assertEquals(-0.5f, u.brightness, 1e-6f)
        assertEquals(0.5f, u.vibrance[0], 1e-6f)
        assertEquals(2.5f, tables.uniforms(PointSliders(saturation = 50)).saturation, 1e-6f) // 1 + 3 v/100
        val warm = tables.uniforms(PointSliders(warmth = 100)).wbGain
        assertEquals(0.25f * 0.9615f * 0.5f, warm[0], 1e-6f)
        assertEquals(-0.25f * 0.1923f * 0.5f, warm[1], 1e-6f)
    }

    @Test
    fun shadowsAbove0IsLocalAndSetsNothing() {
        assertEquals(0, tables.uniforms(PointSliders(shadows = 100)).stages)
        assertTrue(tables.uniforms(PointSliders(shadows = -100)).stages != 0)
    }

    @Test
    fun untouchedLocalSlidersRunNoPass() {
        val u = tables.local(PointSliders(), LocalSliders(), PixelSize(4032, 3024), analysisEdge)
        assertEquals(listOf(false, false, false), listOf(u.noise, u.local, u.definition))
        assertEquals(0, u.preMargin)
    }

    @Test
    fun localSlidersHitTheMeasuredStrengthsAndFallToZero() {
        val size = PixelSize(4032, 3024)
        val full = tables.local(PointSliders(shadows = 100), LocalSliders(definition = 100, noise = 100), size, analysisEdge)
        assertEquals(true, full.local)
        assertEquals(1.74f + 1f, (full.groups.getValue("definition")["u_K"] as FloatArray)[0], 1e-6f)
        assertEquals(0.12f, full.groups.getValue("definition")["u_detailCap"] as Float, 0f)
        assertEquals(2.24f, full.noiseK[0], 1e-6f)
        assertEquals(2.24f * 1.4f, full.noiseK[1], 1e-5f)
        assertEquals(64, full.preMargin)
        val half = tables.local(PointSliders(), LocalSliders(definition = 12), size, analysisEdge)
        assertEquals(1f + 0.32f * 12 / 25, (half.groups.getValue("definition")["u_K"] as FloatArray)[0], 1e-6f) // linear down to 0
        assertEquals(PixelSize(512, 384), half.analysis)
    }

    @Test
    fun shadowsAndBrillianceAddTheirDeviationsAndOffsets() {
        val size = PixelSize(4032, 3024)
        fun a(p: PointSliders, l: LocalSliders) = tables.local(p, l, size, analysisEdge).groups.getValue("local")["u_A"] as FloatArray
        val both = a(PointSliders(shadows = 100), LocalSliders(brilliance = 100))
        val one = a(PointSliders(shadows = 100), LocalSliders())
        val other = a(PointSliders(), LocalSliders(brilliance = 100))
        for (i in both.indices) assertEquals(one[i] + other[i], both[i], 1e-6f)
    }

    @Test
    fun theGuideRadiusHoldsTheTapsOfTheBlur() {
        for (edge in listOf(512, 2048, 4032)) {
            val g = tables.local(PointSliders(shadows = 50), LocalSliders(), PixelSize(edge, edge * 3 / 4), analysisEdge).groups.getValue("guide_local")
            assertTrue((g["u_radius"] as Int) >= Math.ceil(3.0 * (g["u_sigma"] as Float)).toInt() - 1)
        }
    }

    @Test
    fun aDisplayP3SourceClipsInItsOwnPrimaries() {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        assertArrayEquals(identity, tables.uniforms(PointSliders(exposure = 100), Primaries.DISPLAY_P3).clipTo, 0f)
    }

    @Test
    fun untouchedSpatialSlidersRunNoPass() {
        val u = tables.spatial(SpatialSliders(), PixelSize(4032, 3024))
        assertEquals(false, u.sharpness)
        assertEquals(false, u.vignette)
        assertEquals(0, u.margin)
    }

    @Test
    fun sharpnessHitsTheMeasuredPointsAndScalesWithTheLongEdge() {
        val size = PixelSize(4032, 3024)
        for ((v, amount) in listOf(25 to 0.81f, 50 to 1.79f, 75 to 2.05f, 100 to 2.21f)) {
            assertEquals(amount, tables.spatial(SpatialSliders(sharpness = v), size).amount, 1e-6f)
        }
        assertEquals(0.81f * 12 / 25, tables.spatial(SpatialSliders(sharpness = 12), size).amount, 1e-6f) // linear down to 0
        assertEquals(1.72f, tables.spatial(SpatialSliders(sharpness = 50), size).sigma, 1e-5f)
        assertEquals(1.72f, tables.spatial(SpatialSliders(sharpness = 50), PixelSize(3024, 4032)).sigma, 1e-5f)
        val preview = tables.spatial(SpatialSliders(sharpness = 50), PixelSize(2048, 1536))
        assertEquals(1.72f * 2048 / 4032, preview.sigma, 1e-5f)
        assertEquals(21f / 255f, preview.limit, 1e-7f)
    }

    @Test
    fun theSharpnessMarginHoldsTheTapsOfTheBlur() {
        for (edge in listOf(512, 2048, 4032, 8160)) {
            val u = tables.spatial(SpatialSliders(sharpness = 100), PixelSize(edge, edge * 3 / 4))
            assertTrue(u.margin >= Math.ceil(3.0 * u.sigma).toInt())
        }
    }

    @Test
    fun vignetteHitsTheMeasuredPointsAndFallsToZero() {
        val size = PixelSize(4000, 3000)
        val dark = tables.spatial(SpatialSliders(vignette = 100), size)
        assertEquals(0, dark.vignetteMode)
        assertEquals(listOf(0.955f, 0.46f, 1.0f), listOf(dark.strength, dark.r0, dark.r1))
        val bright = tables.spatial(SpatialSliders(vignette = -50), size)
        assertEquals(1, bright.vignetteMode)
        assertEquals(listOf(2.2f, 0.63f, 1.16f), listOf(bright.strength, bright.r0, bright.r1))
        val weak = tables.spatial(SpatialSliders(vignette = 25), size)
        assertEquals(0.83f / 2, weak.strength, 1e-6f)
        assertEquals(0.47f, weak.r0, 1e-6f) // r0 and r1 stay below the first measured point
        assertEquals(false, tables.spatial(SpatialSliders(vignette = 0), size).vignette)
    }

    @Test
    fun theKnotCountsAreThoseOfTheShader() {
        val shader = File("src/main/assets/shader/tone.frag").readText()
        assertTrue(shader.contains("u_curve[${tables.curveKnots}]"))
        assertTrue(shader.contains("u_chroma[${tables.chromaKnots}]"))
    }
}
