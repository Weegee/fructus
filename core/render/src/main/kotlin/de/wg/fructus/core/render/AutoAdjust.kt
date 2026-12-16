// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** What Auto starts from: every slider value as the person set it, and what the photo says about itself. */
data class AutoInput(
    val current: Map<String, Int>,
    val primaries: Primaries,
    /** The exposure compensation of the camera in EV (EXIF), taken as intent. */
    val exposureBiasEv: Double,
    /** The photo carries an Ultra HDR gain map: its bright base image is no clipping. */
    val gainMap: Boolean,
)

/** Absolute values for every slider of [AutoAdjust.sliders], and the same values before rounding. */
class AutoResult(val values: Map<String, Int>, val raw: Map<String, Double>)

/**
 * Auto: absolute values for the sliders of `shader/auto.json` (the set W) from the measure image
 * ([GlesRenderer.measure]), linear light after the local and tone passes. The measure image is taken with every
 * slider of W at 0 and every other slider as the person set it, so a second Auto in a row gives the same values.
 *
 * Method "a" computes every value in one pass from statistics of that image (median to mid grey for Exposure,
 * clip shares for Black Point, mid-tone chroma for Vibrance, shades of grey for Tint), then shrinks the values
 * until the highlight limit of `protect` holds. `bench/automap.py` is the twin of this class;
 * `bench/reference/auto-check.json` binds the two. The rules match it exactly: double precision, percentiles
 * with linear interpolation, rounding as floor(x + 0.5), block means with a whole factor.
 *
 * [slidersJson] is `shader/sliders.json`, for the colour shift of Warmth and Tint.
 */
class AutoAdjust(json: String, slidersJson: String) {
    private val root = MiniJson.parse(json) as Map<*, *>
    private val a = root["a"] as Map<*, *>
    private val protect = root["protect"] as Map<*, *>
    private val method = root["method"] as String
    private val colourShift = (MiniJson.parse(slidersJson) as Map<*, *>)["colourShift"] as Map<*, *>

    /** The sliders Auto sets (W), with the keys of `Adjustment.key`. */
    val sliders: List<String> = (root["sliders"] as List<*>).map { it as String }

    init {
        require(method == "a") { "unknown method \"$method\" in auto.json" }
    }

    private fun num(key: String) = (a[key] as Number).toDouble()

    private fun guard(key: String) = (protect[key] as Number).toDouble()

    /** The values of W for [input]; [measure] gives the measure image for a set of slider values (zeros left out). */
    fun compute(input: AutoInput, measure: (Map<String, Int>) -> MeasureImage): AutoResult {
        val cached = HashMap<Map<String, Int>, MeasureImage>()
        val cachedMeasure = { s: Map<String, Int> ->
            val key = s.filterValues { it != 0 }.toSortedMap()
            cached.getOrPut(key) { measure(key) }
        }
        val zeroed = input.current.filter { (k, v) -> k !in sliders && v != 0 }
        var raw = rulesA(Pixels(cachedMeasure(zeroed)), input)
        raw = protectClipping(cachedMeasure, zeroed, raw, input.primaries)
        val values = LinkedHashMap<String, Int>()
        val rawW = LinkedHashMap<String, Double>()
        for (key in sliders) {
            values[key] = clamp(rnd(raw[key] ?: 0.0).toDouble(), -100.0, 100.0).toInt()
            rawW[key] = raw[key] ?: 0.0
        }
        return AutoResult(values, rawW)
    }

    // -- method A ---------------------------------------------------------------------------------------

    private fun rulesA(m: Pixels, input: AutoInput): LinkedHashMap<String, Double> {
        val raw = LinkedHashMap<String, Double>()
        val luma = luma(input.primaries)
        val y = m.luminance(luma)

        // a. Exposure: the median to a mid grey target, shifted by the photographer's exposure compensation.
        val mid = max(percentile(y, 50.0), 1e-6)
        var ev = clamp(log2(num("targetMid") * 2.0.pow(num("biasWeight") * input.exposureBiasEv) / mid), -num("maxEv"), num("maxEv"))
        ev = protectExposure(ev, m, y)
        raw["exposure"] = 50.0 * ev
        val gain = 2.0.pow(ev)
        val ye = DoubleArray(y.size) { y[it] * gain }

        // b. Black Point: the darkest blackClip share of the pixels to blackTarget.
        val low = percentile(ye, 100.0 * num("blackClip"))
        val blackTarget = num("blackTarget")
        raw["black_point"] = if (low > blackTarget) clamp(2000.0 * (low - blackTarget) / (1.0 - blackTarget), 0.0, num("maxBlack")) else 0.0

        // c. Contrast: the spread between the quartiles, in stops, to spreadTarget.
        val q1 = max(percentile(ye, 25.0), 1e-6)
        val q3 = max(percentile(ye, 75.0), 1e-6)
        raw["contrast"] = clamp(num("contrastGain") * (num("spreadTarget") - log2(q3 / q1)), -num("maxContrast"), num("maxContrast"))

        // d. Highlights: pull the bright end down when it comes close to white (not for a gain map's base image).
        val h = percentile(ye, 99.0)
        val hiStart = num("hiStart")
        raw["highlights"] = if (!input.gainMap && h > hiStart) {
            clamp(-100.0 * num("hiGain") * (h - hiStart) / (1.0 - hiStart), -num("maxHighlights"), 0.0)
        } else {
            0.0
        }

        // e. Shadows: the gain an exposure fusion of three exposures gives the darkest pixels, through the table.
        val table = (a["shadowsTable"] as List<*>?).orEmpty().map { r -> (r as List<*>).map { (it as Number).toDouble() } }
        raw["shadows"] = if (table.isNotEmpty()) {
            clamp(interp(fusionGain(y, m.width, m.height, ev), table.map { it[0] }, table.map { it[1] }), 0.0, num("maxShadows"))
        } else {
            0.0
        }

        // f. Vibrance and Saturation: the mean Oklab chroma of the mid tones to chromaTarget.
        val lo = percentile(ye, 5.0)
        val hi = percentile(ye, 95.0)
        val chromas = ArrayList<Double>()
        for (i in ye.indices) {
            if (ye[i] >= lo && ye[i] <= hi) {
                val c = toSrgb(doubleArrayOf(m.rgb[i * 3] * gain, m.rgb[i * 3 + 1] * gain, m.rgb[i * 3 + 2] * gain), input.primaries)
                val lab = oklab(DoubleArray(3) { clamp(c[it], 0.0, 1.0) })
                chromas.add(hypot(lab[1], lab[2]))
            }
        }
        val chroma = if (chromas.isNotEmpty()) chromas.average() else num("chromaTarget")
        raw["vibrance"] = clamp(num("vibGain") * (num("chromaTarget") - chroma), 0.0, num("maxVibrance"))
        raw["saturation"] = clamp(num("satGain") * (num("chromaTarget") - chroma), -30.0, 30.0)

        // g. Brilliance: only for a wide spread between the 5th and 95th percentile. Brightness stays.
        val d = log2(max(percentile(y, 95.0), 1e-6) / max(percentile(y, 5.0), 1e-6))
        raw["brilliance"] = clamp(num("brilGain") * max(0.0, d - num("brilSpread")), 0.0, num("maxBrilliance"))
        raw["brightness"] = 0.0

        // h. Warmth and Tint: shades of grey, unless the cast is small or one hue fills the frame.
        raw["warmth"] = (input.current["warmth"] ?: 0).toDouble()
        raw["tint"] = (input.current["tint"] ?: 0).toDouble()
        if ("warmth" in sliders || "tint" in sliders) whiteBalance(m, input.primaries, raw)
        return raw
    }

    private fun whiteBalance(m: Pixels, primaries: Primaries, raw: MutableMap<String, Double>) {
        val luma = luma(primaries)
        val small = blockMean(m.rgb, m.width, m.height, 3, WB_EDGE)
        val sel = ArrayList<DoubleArray>()
        for (i in 0 until small.size / 3) {
            val r = small[i * 3]
            val g = small[i * 3 + 1]
            val b = small[i * 3 + 2]
            if (r * luma[0] + g * luma[1] + b * luma[2] > 0.02 && max(r, max(g, b)) < 0.95) sel.add(doubleArrayOf(r, g, b))
        }
        if (sel.isEmpty()) return
        val p = num("wbP")
        val e = light(sel, p)
        val free = listOf("warmth", "tint").filter { it in sliders }
        val (warmth, tint, cast) = wbSliders(sel, primaries, free)
        val le = oklab(toSrgb(e, primaries).map { max(it, 0.0) }.toDoubleArray())
        val castAngle = Math.toDegrees(atan2(le[2], le[1]))
        var hits = 0
        for (c in sel) {
            val lab = oklab(toSrgb(c, primaries).map { max(it, 0.0) }.toDoubleArray())
            val angle = Math.toDegrees(atan2(lab[2], lab[1]))
            val diff = abs((angle - castAngle + 180.0).mod(360.0) - 180.0)
            if (hypot(lab[1], lab[2]) > num("domChroma") && diff <= num("domDeg")) hits++
        }
        val dominant = hits.toDouble() / sel.size
        if (cast >= num("wbMin") && dominant <= num("domShare")) {
            if ("warmth" in sliders) raw["warmth"] = clamp(warmth, -num("maxWb"), num("maxWb"))
            if ("tint" in sliders) raw["tint"] = clamp(tint, -num("maxWb"), num("maxWb"))
        }
    }

    /** Mean gain an exposure fusion (exposures -1, 0, +1 stop around ev; weight a Gauss around 0.5 in the encoded
     *  value) gives the darkest darkShare of the pixels, on the luminance at SHADOW_EDGE px. */
    private fun fusionGain(y: DoubleArray, width: Int, height: Int, ev: Double): Double {
        val small = blockMean(y, width, height, 1, SHADOW_EDGE)
        val sigma = num("fusionSigma")
        val base = DoubleArray(small.size) { max(small[it] * 2.0.pow(ev), 1e-6) }
        val gain = DoubleArray(small.size)
        for (i in small.indices) {
            var sumWe = 0.0
            var sumW = 0.0
            for (k in -1..1) {
                val enc = srgbEncode(min(1.0, small[i] * 2.0.pow(ev + k)))
                val w = exp(-((enc - 0.5) * (enc - 0.5)) / (2.0 * sigma * sigma))
                sumWe += w * enc
                sumW += w
            }
            gain[i] = srgbDecode(sumWe / max(sumW, 1e-12)) / base[i]
        }
        val cut = percentile(base, 100.0 * num("darkShare"))
        var sum = 0.0
        var n = 0
        for (i in base.indices) {
            if (base[i] <= cut) {
                sum += gain[i]
                n++
            }
        }
        return sum / n
    }

    /** A raise of the exposure stops at p99Limit for the 99th percentile of the luminance and is halved until the
     *  share of clipped pixels grows by at most maxClipIncrease. */
    private fun protectExposure(start: Double, m: Pixels, y: DoubleArray): Double {
        if (start <= 0) return start
        var ev = start
        val p99 = percentile(y, 99.0)
        ev = min(ev, if (p99 > 0) max(0.0, log2(guard("p99Limit") / p99)) else ev)
        val code = guard("clipCode")
        val base = clippedShare(m.rgb, 1.0, code)
        repeat(12) {
            if (clippedShare(m.rgb, 2.0.pow(ev), code) - base <= guard("maxClipIncrease")) return ev
            ev /= 2.0
        }
        return ev
    }

    /** While the values let the share of clipped pixels grow by more than maxClipIncrease, or a raised exposure
     *  ends with the 99th percentile above p99Limit, every value except a darkening one shrinks by CLIP_SHRINK;
     *  after CLIP_STEPS rounds those values are 0. */
    private fun protectClipping(
        measure: (Map<String, Int>) -> MeasureImage,
        base: Map<String, Int>,
        start: LinkedHashMap<String, Double>,
        primaries: Primaries,
    ): LinkedHashMap<String, Double> {
        val code = guard("clipCode")
        val luma = luma(primaries)
        val before = clippedShare(Pixels(measure(base)).rgb, 1.0, code)
        val raw = LinkedHashMap(start)
        for (step in 0..CLIP_STEPS) {
            val values = raw.filter { (k, v) -> k in sliders && rnd(v) != 0 }.mapValues { rnd(it.value) }
            val px = Pixels(measure(base + values))
            val tooBright = (values["exposure"] ?: 0) > 0 && percentile(px.luminance(luma), 99.0) > guard("p99Limit")
            if (clippedShare(px.rgb, 1.0, code) - before <= guard("maxClipIncrease") && !tooBright) break
            for (key in raw.keys.toList()) {
                val v = raw.getValue(key)
                if (!(key in DARKENING && v < 0)) raw[key] = if (step == CLIP_STEPS - 1) 0.0 else v * CLIP_SHRINK
            }
        }
        return raw
    }

    // -- Warmth and Tint --------------------------------------------------------------------------------

    /** Warmth and Tint that make the light of [pixels] neutral, times wbStrength, and the length of the cast.
     *  Newton steps on the shift of exposure.frag; with only one of them [free], Gauss-Newton along that slider. */
    private fun wbSliders(pixels: List<DoubleArray>, primaries: Primaries, free: List<String>): Triple<Double, Double, Double> {
        val p = num("wbP")
        val c = pixels.map { toSrgb(it, primaries) }
        val iq0 = iq(light(c, p)).first
        val meanW = c.map { iq(it).second }.average()
        val cast = hypot(iq0[0], iq0[1])
        if (meanW <= 0) return Triple(0.0, 0.0, cast)

        fun residual(shift: DoubleArray): DoubleArray = iq(light(c.map { warmthTint(it, shift) }, p)).first

        val scale = (colourShift["scale"] as Number).toDouble()
        val warmthTemp = (colourShift["warmthTemp"] as Number).toDouble()
        val temp = (colourShift["temp"] as List<*>).map { (it as Number).toDouble() }
        val tintDir = (colourShift["tint"] as List<*>).map { (it as Number).toDouble() }
        val basis = arrayOf(
            doubleArrayOf(scale * (warmthTemp * temp[0] / 100.0), scale * (tintDir[0] / 100.0)),
            doubleArrayOf(scale * (warmthTemp * temp[1] / 100.0), scale * (tintDir[1] / 100.0)),
        )
        val s = num("wbStrength")
        if (free.size == 1) {
            val j = if (free[0] == "warmth") 0 else 1
            val col = doubleArrayOf(basis[0][j], basis[1][j])
            var t = dot(doubleArrayOf(-iq0[0] / meanW, -iq0[1] / meanW), col) / dot(col, col)
            repeat(WB_STEPS) {
                val r = residual(doubleArrayOf(t * col[0], t * col[1]))
                val r2 = residual(doubleArrayOf((t + 1e-2) * col[0], (t + 1e-2) * col[1]))
                val jac = doubleArrayOf((r2[0] - r[0]) / 1e-2, (r2[1] - r[1]) / 1e-2)
                if (dot(jac, jac) < 1e-30) return if (j == 0) Triple(s * t, 0.0, cast) else Triple(0.0, s * t, cast)
                t -= dot(jac, r) / dot(jac, jac)
            }
            return if (j == 0) Triple(s * t, 0.0, cast) else Triple(0.0, s * t, cast)
        }
        var shift = doubleArrayOf(-iq0[0] / meanW, -iq0[1] / meanW)
        for (step in 0 until WB_STEPS) {
            val r = residual(shift)
            if (hypot(r[0], r[1]) < 1e-7) break
            val h = 1e-4
            val ra = residual(doubleArrayOf(shift[0] + h, shift[1]))
            val rb = residual(doubleArrayOf(shift[0], shift[1] + h))
            val jac = arrayOf(doubleArrayOf((ra[0] - r[0]) / h, (rb[0] - r[0]) / h), doubleArrayOf((ra[1] - r[1]) / h, (rb[1] - r[1]) / h))
            val delta = solve2(jac, r) ?: break
            shift = doubleArrayOf(shift[0] - delta[0], shift[1] - delta[1])
        }
        val wt = solve2(basis, shift) ?: doubleArrayOf(0.0, 0.0)
        return Triple(s * wt[0], s * wt[1], cast)
    }

    private companion object {
        const val SHADOW_EDGE = 128
        const val WB_EDGE = 128
        const val WB_STEPS = 6
        const val CLIP_STEPS = 8
        const val CLIP_SHRINK = 0.7

        /** Values that only darken the bright end, when negative: the protection leaves them as they are. */
        val DARKENING = setOf("exposure", "brightness", "highlights")

        val LUMA_SRGB = doubleArrayOf(0.2126, 0.7152, 0.0722)
        val LUMA_P3 = doubleArrayOf(0.2290, 0.6917, 0.0793)

        val P3_TO_SRGB = arrayOf(
            doubleArrayOf(1.224940176, -0.224940176, 0.0),
            doubleArrayOf(-0.042056955, 1.042056955, 0.0),
            doubleArrayOf(-0.019637555, -0.078636046, 1.0982736),
        )

        // The same numbers as exposure.frag (Warmth and Tint).
        val WB_PRIMARIES = arrayOf(
            doubleArrayOf(0.61543, 0.36748, 0.01696),
            doubleArrayOf(0.11483, 0.79794, 0.08778),
            doubleArrayOf(0.01154, 0.06408, 0.92441),
        )
        val YIQ = arrayOf(
            doubleArrayOf(0.299, 0.587, 0.114),
            doubleArrayOf(0.5957, -0.2745, -0.3213),
            doubleArrayOf(0.2115, -0.5226, 0.3111),
        )
        val WB_PRIMARIES_INV = inverse(WB_PRIMARIES)
        val YIQ_INV = inverse(YIQ)

        // Oklab (Ottosson), as bench/measurements/analysis.py.
        val OKLAB_M1 = arrayOf(
            doubleArrayOf(0.4122214708, 0.5363325363, 0.0514459929),
            doubleArrayOf(0.2119034982, 0.6806995451, 0.1073969566),
            doubleArrayOf(0.0883024619, 0.2817188376, 0.6299787005),
        )
        val OKLAB_M2 = arrayOf(
            doubleArrayOf(0.2104542553, 0.7936177850, -0.0040720468),
            doubleArrayOf(1.9779984951, -2.4285922050, 0.4505937099),
            doubleArrayOf(0.0259040371, 0.7827717662, -0.8086757660),
        )

        fun luma(p: Primaries) = if (p == Primaries.DISPLAY_P3) LUMA_P3 else LUMA_SRGB

        /** Rounding of every Auto value: floor(x + 0.5), the same in bench/automap.py. */
        fun rnd(x: Double): Int = floor(x + 0.5).toInt()

        fun clamp(x: Double, lo: Double, hi: Double) = if (x < lo) lo else if (x > hi) hi else x

        fun log2(x: Double) = ln(x) / ln(2.0)

        fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1]

        fun mul(m: Array<DoubleArray>, v: DoubleArray) =
            DoubleArray(3) { m[it][0] * v[0] + m[it][1] * v[1] + m[it][2] * v[2] }

        fun toSrgb(c: DoubleArray, p: Primaries) = if (p == Primaries.DISPLAY_P3) mul(P3_TO_SRGB, c) else c

        fun oklab(c: DoubleArray): DoubleArray {
            val lms = mul(OKLAB_M1, c)
            return mul(OKLAB_M2, DoubleArray(3) { cbrt(lms[it]) })
        }

        /** Percentile with linear interpolation between the sorted neighbours, as numpy.percentile. */
        fun percentile(values: DoubleArray, q: Double): Double {
            val sorted = values.sortedArray()
            val n = sorted.size
            val index = (n - 1) * (q / 100.0)
            val below = floor(index)
            val gamma = index - below
            val i = below.toInt().coerceIn(0, n - 1)
            val j = (below.toInt() + 1).coerceIn(0, n - 1)
            val lo = sorted[i]
            val hi = sorted[j]
            val diff = hi - lo
            return if (gamma >= 0.5) hi - diff * (1 - gamma) else lo + diff * gamma
        }

        /** numpy.interp: linear between the points, held at the ends. */
        fun interp(x: Double, xs: List<Double>, ys: List<Double>): Double {
            if (x <= xs.first()) return ys.first()
            if (x >= xs.last()) return ys.last()
            var j = 0
            while (xs[j + 1] <= x) j++
            val slope = (ys[j + 1] - ys[j]) / (xs[j + 1] - xs[j])
            return slope * (x - xs[j]) + ys[j]
        }

        /** Mean over f x f blocks, f = ceil(long edge / edge); edge blocks average only the pixels that exist. */
        fun blockMean(img: DoubleArray, width: Int, height: Int, channels: Int, edge: Int): DoubleArray {
            val f = max(1, ceil(max(width, height).toDouble() / edge).toInt())
            if (f == 1) return img
            val ow = (width + f - 1) / f
            val oh = (height + f - 1) / f
            val out = DoubleArray(ow * oh * channels)
            for (by in 0 until oh) for (bx in 0 until ow) {
                var count = 0
                for (yy in by * f until min(height, by * f + f)) for (xx in bx * f until min(width, bx * f + f)) {
                    for (ch in 0 until channels) out[(by * ow + bx) * channels + ch] += img[(yy * width + xx) * channels + ch]
                    count++
                }
                for (ch in 0 until channels) out[(by * ow + bx) * channels + ch] /= count.toDouble()
            }
            return out
        }

        fun srgbEncode(x: Double): Double {
            val lin = clamp(x, 0.0, 1.0)
            return if (lin <= 0.0031308) lin * 12.92 else 1.055 * lin.pow(1 / 2.4) - 0.055
        }

        fun srgbDecode(enc: Double): Double = if (enc <= 0.04045) enc / 12.92 else ((enc + 0.055) / 1.055).pow(2.4)

        /** Share of pixels whose largest channel, times [gain], reaches [code] once encoded. */
        fun clippedShare(rgb: DoubleArray, gain: Double, code: Double): Double {
            var n = 0
            val count = rgb.size / 3
            for (i in 0 until count) {
                val top = max(rgb[i * 3] * gain, max(rgb[i * 3 + 1] * gain, rgb[i * 3 + 2] * gain))
                if (srgbEncode(top) * 255.0 >= code - 0.5) n++
            }
            return n.toDouble() / count
        }

        /** Shades of grey: the colour of the light as the Minkowski p-mean of every channel. */
        fun light(c: List<DoubleArray>, p: Double) = DoubleArray(3) { ch -> c.map { max(it[ch], 0.0).pow(p) }.average().pow(1.0 / p) }

        /** I, Q and the weight chroma^0.4 of a linear sRGB colour, as warmthTint in exposure.frag sees them. */
        fun iq(c: DoubleArray): Pair<DoubleArray, Double> {
            val q = mul(WB_PRIMARIES, c).map { clamp(it, 0.0, 1.0) }.toDoubleArray()
            val yiq = mul(YIQ, DoubleArray(3) { sqrt(sqrt(q[it])) })
            val chroma = min(1.0, 2.0 * hypot(yiq[1], yiq[2]))
            return doubleArrayOf(yiq[1], yiq[2]) to (if (chroma > 0) max(chroma, 1e-300).pow(0.4) else 0.0)
        }

        /** warmthTint of exposure.frag on one linear sRGB colour: I and Q of the fourth root move by w · shift. */
        fun warmthTint(c: DoubleArray, shift: DoubleArray): DoubleArray {
            val q = mul(WB_PRIMARIES, c)
            val k = DoubleArray(3) { clamp(q[it], 0.0, 1.0) }
            val yiq = mul(YIQ, DoubleArray(3) { sqrt(sqrt(k[it])) })
            val chroma = min(1.0, 2.0 * hypot(yiq[1], yiq[2]))
            val w = if (chroma > 0) max(chroma, 1e-300).pow(0.4) else 0.0
            yiq[1] += w * shift[0]
            yiq[2] += w * shift[1]
            val r = mul(YIQ_INV, yiq).map { max(it, 0.0).pow(4) }
            return mul(WB_PRIMARIES_INV, DoubleArray(3) { r[it] + (q[it] - k[it]) })
        }

        fun solve2(m: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
            val det = m[0][0] * m[1][1] - m[0][1] * m[1][0]
            if (det == 0.0) return null
            return doubleArrayOf((b[0] * m[1][1] - m[0][1] * b[1]) / det, (m[0][0] * b[1] - m[1][0] * b[0]) / det)
        }

        fun inverse(m: Array<DoubleArray>): Array<DoubleArray> {
            val (a, b, c) = m[0].toList()
            val (d, e, f) = m[1].toList()
            val (g, h, i) = m[2].toList()
            val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
            return arrayOf(
                doubleArrayOf((e * i - f * h) / det, (c * h - b * i) / det, (b * f - c * e) / det),
                doubleArrayOf((f * g - d * i) / det, (a * i - c * g) / det, (c * d - a * f) / det),
                doubleArrayOf((d * h - e * g) / det, (b * g - a * h) / det, (a * e - b * d) / det),
            )
        }
    }

    /** The RGB of a measure image in double precision, three values per pixel. */
    private class Pixels(image: MeasureImage) {
        val width = image.width
        val height = image.height
        val rgb = DoubleArray(width * height * 3) { image.rgba[(it / 3) * 4 + it % 3].toDouble() }

        fun luminance(luma: DoubleArray) = DoubleArray(width * height) { rgb[it * 3] * luma[0] + rgb[it * 3 + 1] * luma[1] + rgb[it * 3 + 2] * luma[2] }
    }
}
