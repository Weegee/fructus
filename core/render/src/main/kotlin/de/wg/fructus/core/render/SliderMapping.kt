// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.abs
import kotlin.math.ceil

/** Values of the point sliders, whole numbers from -100 to 100; 0 changes nothing. */
data class PointSliders(
    val exposure: Int = 0,
    val blackPoint: Int = 0,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
    val saturation: Int = 0,
    val vibrance: Int = 0,
    val warmth: Int = 0,
    val tint: Int = 0,
)

/** Values of the spatial sliders: Sharpness 0 to 100 (step 13), Vignette -100 to 100 (step 14); 0 changes nothing. */
data class SpatialSliders(
    val sharpness: Int = 0,
    val vignette: Int = 0,
)

/**
 * The numbers of the sharpness passes (`sharpen_*.frag`) and the vignette pass (`vignette.frag`) for an
 * output of one size. A stage that is [sharpness] or [vignette] false is not run at all. [margin] is the
 * number of texels the sharpness passes read around a tile.
 */
class SpatialUniforms(
    val sharpness: Boolean,
    val vignette: Boolean,
    val margin: Int,
    val amount: Float,
    /** The cut of the detail, in encoded units (codes / 255). */
    val limit: Float,
    /** Radius of the blur in texels. */
    val sigma: Float,
    /** 0 darkens, 1 brightens. */
    val vignetteMode: Int,
    val strength: Float,
    val r0: Float,
    val r1: Float,
)

/**
 * The numbers the exposure and tone passes take (see exposure.frag and tone.frag). The tables
 * hold [SliderTables.curveKnots] rows of four floats (curve) and [SliderTables.chromaKnots] rows
 * of four floats (chroma), x/y/z in the slots named in tone.frag.
 */
class ToneUniforms(
    val blackPoint: Float,
    val ev: Float,
    val stages: Int,
    val curve: FloatArray,
    val chroma: FloatArray,
    val brightness: Float,
    val contrast: Float,
    val wbGain: FloatArray,
    val saturation: Float,
    val vibrance: FloatArray,
    /** Row-major 3x3 matrices of the clip to the Display P3 container; `u_clipTo` takes the working primaries to P3. */
    val clipTo: FloatArray,
    val clipFrom: FloatArray,
)

/**
 * Slider values to shader numbers, from the scales measured on the reference phone. The scales
 * and curve tables are in `shader/sliders.json`; `bench/slidermap.py` is the Python twin and
 * both are checked against `bench/referenz/mapping-check.json`. Shadows above 0 is a local
 * slider and sets nothing here; the spatial sliders go through [spatial].
 */
class SliderTables(json: String) {
    private val root = MiniJson.parse(json) as Map<*, *>

    private fun map(vararg keys: String): Map<*, *> = keys.fold(root as Map<*, *>) { m, k -> m[k] as Map<*, *> }
    private fun num(m: Map<*, *>, key: String) = (m[key] as Number).toDouble()
    private fun list(m: Map<*, *>, key: String) = (m[key] as List<*>).map { (it as Number).toDouble() }
    private fun rows(m: Map<*, *>, key: String) = (m[key] as List<*>).map { r -> (r as List<*>).map { (it as Number).toDouble() } }

    private val stageBits = map("stages").mapValues { (it.value as Number).toInt() }
    val curveKnots = (map("knots")["curve"] as Number).toInt()
    val chromaKnots = (map("knots")["chroma"] as Number).toInt()

    private fun bit(name: String) = stageBits.getValue(name)

    /** Linear blend of measured [rows] at their slider [values], with [neutral] at 0. */
    private fun blend(v: Double, values: List<Double>, rows: List<List<Double>>, neutral: List<Double>): List<Double> {
        val pairs = (values.zip(rows) + (0.0 to neutral)).sortedBy { it.first }
        if (v <= pairs.first().first) return pairs.first().second
        if (v >= pairs.last().first) return pairs.last().second
        val i = pairs.indices.last { pairs[it].first <= v }
        if (pairs[i].first == v) return pairs[i].second
        val w = (v - pairs[i].first) / (pairs[i + 1].first - pairs[i].first)
        return pairs[i].second.indices.map { pairs[i].second[it] * (1 - w) + pairs[i + 1].second[it] * w }
    }

    /** Piecewise linear through the measured points and ([start] at slider value 0). */
    private fun interp(v: Double, xs: List<Double>, ys: List<Double>, start: Double = 0.0): Double {
        val px = listOf(0.0) + xs
        val py = listOf(start) + ys
        if (v <= px.first()) return py.first()
        if (v >= px.last()) return py.last()
        val i = px.indices.last { px[it] <= v }
        return py[i] + (py[i + 1] - py[i]) * (v - px[i]) / (px[i + 1] - px[i])
    }

    private fun table(name: String, v: Double, key: String, neutral: List<Double>, scale: Double): List<Double> {
        val t = map("tables", name)
        return blend(v, list(t, "values"), rows(t, key).map { r -> r.map { it / scale } }, neutral)
    }

    fun uniforms(p: PointSliders, primaries: Primaries = Primaries.SRGB): ToneUniforms {
        val curve = FloatArray(curveKnots * 4)
        val chroma = FloatArray(chromaKnots * 4) { 1f }
        val ident = List(curveKnots) { it.toDouble() / (curveKnots - 1) }
        val ones = List(chromaKnots) { 1.0 }
        for (i in 0 until curveKnots) for (s in 0 until 3) curve[i * 4 + s] = ident[i].toFloat()
        var stages = 0
        fun setCurve(slot: Int, values: List<Double>) = values.forEachIndexed { i, x -> curve[i * 4 + slot] = x.toFloat() }
        fun setChroma(slot: Int, values: List<Double>) = values.forEachIndexed { i, x -> chroma[i * 4 + slot] = x.toFloat() }

        if (p.highlights != 0) {
            stages = stages or bit("highlights")
            setCurve(0, table("highlights", p.highlights.toDouble(), "curve", ident, 255.0))
            setChroma(0, table("highlights", p.highlights.toDouble(), "chroma", ones, 1.0))
        }
        if (p.shadows < 0) {
            stages = stages or bit("shadows")
            setCurve(1, table("shadows", p.shadows.toDouble(), "curve", ident, 255.0))
            setChroma(1, table("shadows", p.shadows.toDouble(), "chroma", ones, 1.0))
        }
        var brightness = 0.0
        if (p.brightness > 0) {
            stages = stages or bit("brightnessUp")
            val b = map("brightnessUp")
            brightness = interp(p.brightness.toDouble(), list(b, "values"), list(b, "s"))
        } else if (p.brightness < 0) {
            stages = stages or bit("brightnessDown")
            setCurve(2, table("brightnessDown", p.brightness.toDouble(), "curve", ident, 255.0))
        }
        var contrast = 0.0
        if (p.contrast != 0) {
            stages = stages or bit("contrast")
            contrast = num(root, "contrastAmplitude") * p.contrast / 100.0
        }
        var wb = listOf(1.0, 1.0, 1.0)
        for ((key, value) in listOf("warmth" to p.warmth, "tint" to p.tint)) {
            if (value == 0) continue
            stages = stages or bit("warmthTint")
            val g = map(key)
            val gain = blend(value.toDouble(), list(g, "values"), rows(g, "gains"), listOf(1.0, 1.0, 1.0))
            wb = wb.indices.map { wb[it] * gain[it] }
        }
        var saturation = 1.0
        if (p.saturation != 0) {
            stages = stages or bit("saturation")
            val v = p.saturation.toDouble()
            saturation = 1.0 + (if (v < 0) v else num(root, "saturationGainUp") * v) / 100.0
        }
        var vibrance = listOf(0.0, 0.0, 0.0)
        if (p.vibrance < 0) {
            stages = stages or bit("vibrance")
            vibrance = listOf(p.vibrance / 100.0, 0.0, 1.0)
        } else if (p.vibrance > 0) {
            stages = stages or bit("vibrance")
            val vb = map("vibrance")
            val v = p.vibrance.toDouble()
            vibrance = listOf(0.0, interp(v, list(vb, "values"), list(vb, "a")), interp(v, list(vb, "values"), list(vb, "p"), 1.0))
        }
        val clip = map("clip")
        fun matrix(key: String) = rows(clip, key).flatten().map { it.toFloat() }.toFloatArray()
        return ToneUniforms(
            blackPoint = (num(root, "blackPointPerUnit") * p.blackPoint).toFloat(),
            ev = (num(root, "exposureEvPerUnit") * p.exposure).toFloat(),
            stages = stages, curve = curve, chroma = chroma,
            brightness = brightness.toFloat(), contrast = contrast.toFloat(),
            wbGain = wb.map { it.toFloat() }.toFloatArray(), saturation = saturation.toFloat(),
            vibrance = vibrance.map { it.toFloat() }.toFloatArray(),
            clipTo = if (primaries == Primaries.SRGB) matrix("srgbToP3") else IDENTITY,
            clipFrom = if (primaries == Primaries.SRGB) matrix("p3ToSrgb") else IDENTITY,
        )
    }

    /**
     * Steps 13 and 14 for an output of [output] pixels. Sharpness: amount linear between the measured points
     * and down to 0; the radius scales with the long edge of the output, so the preview at 2048 px and the
     * export look alike. Vignette: strength, r0 and r1 linear between the measured points; below the first
     * the strength falls linearly to 0 and r0 and r1 stay.
     */
    fun spatial(s: SpatialSliders, output: PixelSize): SpatialUniforms {
        val sh = map("sharpness")
        val vg = map("vignette")
        val amount = interp(s.sharpness.toDouble(), list(sh, "values"), list(sh, "amount"))
        val sigma = num(sh, "sigma") * maxOf(output.width, output.height) / num(sh, "refEdge")
        val v = s.vignette.toDouble()
        val side = map("vignette", if (v > 0) "dark" else "bright")
        val a = abs(v)
        val xs = list(side, "values")
        val r0 = list(side, "r0")
        val r1 = list(side, "r1")
        val strength = interp(a, xs, list(side, "strength"))
        return SpatialUniforms(
            sharpness = amount > 0.0,
            vignette = strength != 0.0,
            margin = if (amount > 0.0) ceil(3.0 * sigma).toInt() + 1 else 0,
            amount = amount.toFloat(),
            limit = (num(sh, "limit") / 255.0).toFloat(),
            sigma = sigma.toFloat(),
            vignetteMode = if (v >= 0) 0 else 1,
            strength = strength.toFloat(),
            r0 = interp(a, xs, r0, r0[0]).toFloat(),
            r1 = interp(a, xs, r1, r1[0]).toFloat(),
        )
    }

    private companion object {
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
}
