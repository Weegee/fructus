// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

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

/** Values of the local sliders: Brilliance -100 to 100, Definition and Noise Reduction 0 to 100 (Shadows above 0 is in [PointSliders]). */
data class LocalSliders(
    val brilliance: Int = 0,
    val definition: Int = 0,
    val noise: Int = 0,
)

/**
 * The numbers of the local passes (step 2 Noise Reduction, step 6 Shadows above 0 and Brilliance, step 11
 * Definition) for a source of one size. [noise], [local] and [definition] say whether the passes run at all.
 * [preMargin] is the number of texels the noise passes read around a tile. [noiseK] is `u_k` of the noise
 * passes. [analysis] is the size of the analysis image the guides are computed from. [groups] holds, per
 * group named in `chain.json`, the uniforms of the passes of that group: `Float`, `Int` or a `FloatArray`
 * (an array of eight floats is a uniform array).
 */
class LocalUniforms(
    val noise: Boolean,
    val local: Boolean,
    val definition: Boolean,
    val preMargin: Int,
    val noiseK: FloatArray,
    val analysis: PixelSize,
    val groups: Map<String, Map<String, Any>>,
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
 * both are checked against `bench/reference/mapping-check.json`. Shadows above 0 is a local
 * slider and sets nothing here; the spatial sliders go through [spatial] and the local ones through [local].
 */
class SliderTables(json: String) {
    private val root = MiniJson.parse(json) as Map<*, *>

    private fun map(vararg keys: String): Map<*, *> = keys.fold(root as Map<*, *>) { m, k -> m[k] as Map<*, *> }
    private fun num(m: Map<*, *>, key: String) = (m[key] as Number).toDouble()
    private fun list(m: Map<*, *>, key: String) = (m[key] as List<*>).map { (it as Number).toDouble() }
    private fun rows(m: Map<*, *>, key: String) = (m[key] as List<*>).map { r -> (r as List<*>).map { (it as Number).toDouble() } }

    private val stageBits = map("stages").mapValues { (it.value as Number).toInt() }
    /** Texels the wavelet noise passes read around a tile; the body filter's denoise reads as many. */
    val noiseMargin: Int = (map("local", "noise")["margin"] as Number).toInt()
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

    /**
     * True when exposure.frag changes no value with [t]: no Black Point, no Exposure and the stage of Warmth and
     * Tint off. Its input then passes through unchanged (rounding a half float to a half float gives it back).
     */
    fun exposurePassIsIdle(t: ToneUniforms): Boolean = t.blackPoint == 0f && t.ev == 0f && (t.stages and bit("warmthTint")) == 0

    /**
     * Everything exposure.frag reads of [t]: Black Point, Exposure, whether the stage of Warmth and Tint is on (the
     * only stage it looks at), their shift and the matrix that tells it the primaries. Two results of that pass
     * on the same input are the same when these are.
     */
    fun exposurePassInputs(t: ToneUniforms): List<Any> =
        listOf<Any>(t.blackPoint, t.ev, t.stages and bit("warmthTint"), t.wbGain.toList(), t.clipTo.toList())

    fun uniforms(p: PointSliders, primaries: Primaries = Primaries.SRGB): ToneUniforms {
        val curve = FloatArray(curveKnots * 4)
        val chroma = FloatArray(chromaKnots * 4) { 1f }
        val ident = List(curveKnots) { it.toDouble() / (curveKnots - 1) }
        val ones = List(chromaKnots) { 1.0 }
        for (i in 0 until curveKnots) for (s in 0 until 3) curve[i * 4 + s] = ident[i].toFloat()
        // Exposure and Black Point leave values outside the range; the tone pass clips them.
        var stages = if (p.exposure != 0 || p.blackPoint != 0) bit("clip") else 0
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
        if (p.brightness != 0) {
            stages = stages or bit(if (p.brightness > 0) "brightnessUp" else "brightnessDown")
            brightness = num(root, "brightnessPerUnit") * p.brightness
        }
        var contrast = 0.0
        if (p.contrast != 0) {
            stages = stages or bit("contrast")
            contrast = num(root, "contrastPerUnit") * p.contrast
        }
        var wb = listOf(0.0, 0.0, 0.0)
        if (p.warmth != 0 || p.tint != 0) {
            stages = stages or bit("warmthTint")
            val cs = map("colourShift")
            val temp = num(cs, "warmthTemp") * p.warmth / 100.0
            val tint = p.tint / 100.0
            val t = list(cs, "temp")
            val n = list(cs, "tint")
            wb = listOf(num(cs, "scale") * (temp * t[0] + tint * n[0]), num(cs, "scale") * (temp * t[1] + tint * n[1]), 0.0)
        }
        var saturation = 1.0
        if (p.saturation != 0) {
            stages = stages or bit("saturation")
            val v = p.saturation.toDouble()
            saturation = 1.0 + (if (v < 0) v else num(root, "saturationGainUp") * v) / 100.0
        }
        var vibrance = listOf(0.0, 0.0, 0.0)
        if (p.vibrance != 0) {
            stages = stages or bit("vibrance")
            vibrance = listOf(num(root, "vibranceAmountPerUnit") * p.vibrance, 0.0, 0.0)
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

    /**
     * Steps 2, 6 and 11 for a source of [source] pixels. Shadows above 0 and Brilliance share step 6: both are
     * a strength (linear between the measured values and down to 0) times a measured table of offsets and gain
     * deviations, and their offsets and deviations add up. Definition is one gain with the detail limited to
     * a cap; Noise Reduction is the threshold of the wavelet shrinkage. The guides are computed on an analysis
     * image of [analysisEdge] pixels on the long edge, the size `chain.json` names.
     */
    fun local(p: PointSliders, l: LocalSliders, source: PixelSize, analysisEdge: Int): LocalUniforms {
        val nodes = 8

        fun strength(key: String, value: Double): Double {
            val t = map("local", key)
            return interp(value, list(t, "values"), list(t, "strength"))
        }

        fun model(key: String, value: Double): Pair<List<Double>, List<Double>> {
            val t = map("local", key)
            val s = strength(key, value)
            return list(t, "a").map { s * it / 255.0 } to list(t, "k").map { s * (it - 1.0) }
        }

        var a = List(nodes) { 0.0 }
        var dk = List(nodes) { 0.0 }
        fun add(m: Pair<List<Double>, List<Double>>) {
            a = a.indices.map { a[it] + m.first[it] }
            dk = dk.indices.map { dk[it] + m.second[it] }
        }
        if (p.shadows > 0) add(model("shadowsUp", p.shadows.toDouble()))
        if (l.brilliance != 0) add(model(if (l.brilliance > 0) "brillianceUp" else "brillianceDown", abs(l.brilliance).toDouble()))
        val definition = strength("definition", l.definition.toDouble())
        val noise = strength("noise", l.noise.toDouble())
        val noiseTable = map("local", "noise")
        val scale = minOf(1.0, analysisEdge.toDouble() / maxOf(source.width, source.height))
        // Rounded half to even, as the Python twin does.
        val aw = maxOf(1, Math.rint(source.width * scale).toInt())
        val ah = maxOf(1, Math.rint(source.height * scale).toInt())

        val guide = map("local", "guide")
        fun guideGroup(sigmaFraction: Double, edge: Double): Map<String, Any> {
            val sigma = sigmaFraction * maxOf(aw, ah) / sqrt(2.0)
            return mapOf("u_radius" to maxOf(1, ceil(3.0 * sigma).toInt()), "u_sigma" to sigma.toFloat(), "u_eps" to (edge * edge).toFloat())
        }
        val chroma = num(noiseTable, "chroma")
        val definitionCap = num(map("local", "definition"), "cap")
        return LocalUniforms(
            noise = noise > 0.0, local = p.shadows > 0 || l.brilliance != 0, definition = definition > 0.0,
            preMargin = if (noise > 0.0) num(noiseTable, "margin").toInt() else 0,
            noiseK = floatArrayOf(noise.toFloat(), (noise * chroma).toFloat(), (noise * chroma).toFloat()),
            analysis = PixelSize(aw, ah),
            groups = mapOf(
                "local" to mapOf("u_A" to FloatArray(nodes) { a[it].toFloat() }, "u_K" to FloatArray(nodes) { (1.0 + dk[it]).toFloat() }, "u_detailCap" to 0f),
                "definition" to mapOf(
                    "u_A" to FloatArray(nodes), "u_K" to FloatArray(nodes) { (1.0 + definition).toFloat() },
                    "u_detailCap" to (if (definition > 0.0) definitionCap else 0.0).toFloat(),
                ),
                "guide_local" to guideGroup(num(guide, "sigma"), num(guide, "edge")),
                "guide_definition" to guideGroup(num(guide, "definitionSigma"), num(guide, "definitionEdge")),
            ),
        )
    }

    private companion object {
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
}
