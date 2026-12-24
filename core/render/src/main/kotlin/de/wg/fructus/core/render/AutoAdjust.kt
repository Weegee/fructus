// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
 * Method "rich", the one `auto.json` names and the app's Auto uses, has a linear model per slider on L* percentiles
 * of that image, each held to the range of the values it was fitted to.
 * Method "c", the one of the filter Bright, multiplies one recipe of slider values by two strengths per photo, one
 * for light and one for colour; two linear models read them from the same percentiles and the mean chroma.
 * Method "a", kept for comparison, computes every value in one pass from statistics of the image (median to mid
 * grey for Exposure, clip shares for Black Point, mid-tone chroma for Vibrance, shades of grey for Tint). All then
 * shrink the values until the highlight limit of their `protect` holds. `bench/automap.py` is the twin of this class;
 * `bench/reference/auto-check.json` binds the two. The rules match it exactly: double precision, percentiles
 * with linear interpolation, rounding as floor(x + 0.5), block means with a whole factor.
 *
 * The sliders a filter computes for a photo ([FilterModel]) run by the rules of "rich" or "c" on a block of their
 * own; one for "rich" may name other features of the measure image.
 *
 * [slidersJson] is `shader/sliders.json`, for the colour shift of Warmth and Tint.
 * [method] overrides the method `auto.json` names, for a comparison.
 */
class AutoAdjust internal constructor(private val root: Map<*, *>, slidersJson: String, method: String?) {
    constructor(json: String, slidersJson: String, method: String? = null) :
        this(MiniJson.parse(json) as Map<*, *>, slidersJson, method)

    private val method = method ?: root["method"] as String

    init {
        require(this.method in METHODS) { "unknown method \"${this.method}\" in auto.json" }
    }

    /** The block of the method in use; its slider list and highlight limits go before those at the top. */
    private val own = root[this.method] as Map<*, *>
    private val a = root["a"] as Map<*, *>
    private val protect = (own["protect"] ?: root["protect"]) as Map<*, *>
    private val colourShift = (MiniJson.parse(slidersJson) as Map<*, *>)["colourShift"] as Map<*, *>

    /** The sliders Auto sets (W), with the keys of `Adjustment.key`. */
    val sliders: List<String> = ((own["sliders"] ?: root["sliders"]) as List<*>).map { it as String }

    private fun num(key: String) = (a[key] as Number).toDouble()

    private fun guard(key: String) = (protect[key] as Number).toDouble()

    /**
     * A few threads beside the caller's for the loops that work out one value per pixel; they end after two idle
     * seconds. Only such loops are shared out: every pixel's value is computed as on one thread, and whatever
     * adds values up does so afterwards on the caller's thread in the order of the image, so no result depends
     * on the threads.
     */
    private val helpers = ThreadPoolExecutor(HELPERS, HELPERS, 2L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, "FructusAuto").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    /**
     * A loop over [n] pixels cut into slices that [body] (from, until) works through: [start] lets the helpers
     * begin, [finish] has the caller take slices too and returns when all are done. The caller alone would
     * finish them all, so slow or busy helpers only cost their help.
     */
    private inner class Slices(private val n: Int, private val body: (Int, Int) -> Unit) {
        private val count = min(SLICES, max(1, n / SLICE_MIN))
        private val next = AtomicInteger(0)
        private val open = CountDownLatch(count)

        @Volatile
        private var failure: Throwable? = null

        private fun work() {
            while (true) {
                val slice = next.getAndIncrement()
                if (slice >= count) return
                try {
                    body((n.toLong() * slice / count).toInt(), (n.toLong() * (slice + 1) / count).toInt())
                } catch (e: Throwable) {
                    failure = e
                } finally {
                    open.countDown()
                }
            }
        }

        fun start(): Slices {
            repeat(min(HELPERS, count - 1)) { helpers.execute(::work) }
            return this
        }

        fun finish() {
            work()
            open.await()
            failure?.let { throw it }
        }
    }

    /** [body] over the slices of [n] pixels, on the helpers and this thread; returns when all are done. */
    private fun slices(n: Int, body: (Int, Int) -> Unit) = Slices(n, body).start().finish()

    /** The values of W for [input]; [measure] gives the measure image for a set of slider values (zeros left out). */
    fun compute(input: AutoInput, measure: (Map<String, Int>) -> MeasureImage): AutoResult = compute(input, {}, measure)

    /**
     * [compute] with a hint: [prepare] is called with the slider values of [EARLY] as soon as the rules know them,
     * before the measure image with all the values is asked for, so that work which depends only on those can
     * start meanwhile. It changes no value.
     */
    fun compute(input: AutoInput, prepare: (Map<String, Int>) -> Unit, measure: (Map<String, Int>) -> MeasureImage): AutoResult {
        val cached = HashMap<Map<String, Int>, MeasureImage>()
        val cachedMeasure = { s: Map<String, Int> ->
            val key = s.filterValues { it != 0 }.toSortedMap()
            cached.getOrPut(key) { measure(key) }
        }
        val zeroed = input.current.filter { (k, v) -> k !in sliders && v != 0 }
        val first = Pixels(cachedMeasure(zeroed))
        val hint = { early: Map<String, Double> ->
            val values = early.filter { (k, v) -> k in sliders && rnd(v) != 0 }.mapValues { rnd(it.value) }
            val key = (zeroed + values).filterValues { it != 0 }.toSortedMap()
            if (key !in cached) prepare(key)
        }
        var raw = when (method) {
            "a" -> rulesA(first, input, hint)
            "c" -> rulesC(first, input.primaries, hint)
            else -> rulesRich(first, input.primaries, hint)
        }
        raw = protectClipping(cachedMeasure, zeroed, first, raw, input.primaries)
        val values = LinkedHashMap<String, Int>()
        val rawW = LinkedHashMap<String, Double>()
        for (key in sliders) {
            values[key] = clamp(rnd(raw[key] ?: 0.0).toDouble(), -100.0, 100.0).toInt()
            rawW[key] = raw[key] ?: 0.0
        }
        return AutoResult(values, rawW)
    }

    // -- method A ---------------------------------------------------------------------------------------

    private fun rulesA(m: Pixels, input: AutoInput, early: (Map<String, Double>) -> Unit): LinkedHashMap<String, Double> {
        val raw = LinkedHashMap<String, Double>()
        val luma = luma(input.primaries)
        val y = m.luminance(luma)
        val ys = Ranks(y, doubleArrayOf(50.0, 99.0, 95.0, 5.0, 100.0 * num("blackClip"), 25.0, 75.0))

        // a. Exposure: the median to a mid grey target, shifted by the photographer's exposure compensation.
        val mid = max(ys.percentile(50.0), 1e-6)
        var ev = clamp(log2(num("targetMid") * 2.0.pow(num("biasWeight") * input.exposureBiasEv) / mid), -num("maxEv"), num("maxEv"))
        ev = protectExposure(ev, m, ys)
        raw["exposure"] = 50.0 * ev
        val gain = 2.0.pow(ev)
        // A positive gain keeps the order (rounding is monotonic), so the percentiles of the exposed luminance
        // (y times gain) are those of y, times gain.

        // b. Black Point: the darkest blackClip share of the pixels to blackTarget.
        val low = ys.percentile(100.0 * num("blackClip"), gain)
        val blackTarget = num("blackTarget")
        raw["black_point"] = if (low > blackTarget) clamp(2000.0 * (low - blackTarget) / (1.0 - blackTarget), 0.0, num("maxBlack")) else 0.0

        // f, started here: the helpers work out the chroma of the mid tones while h and the hint below run.
        val lo = ys.percentile(5.0, gain)
        val hi = ys.percentile(95.0, gain)
        val p3 = input.primaries == Primaries.DISPLAY_P3
        val chromas = DoubleArray(y.size)
        val midChroma = Slices(y.size) { from, until -> chromaInto(chromas, from, until, m, y, gain, lo, hi, p3) }.start()

        // h, worked out here because its values are among those of the hint: Warmth and Tint by shades of grey,
        // unless the cast is small or one hue fills the frame. It stays on this thread, the one the app asks the
        // system to speed up; on a helper it ran slower than it saved.
        val balance = LinkedHashMap<String, Double>()
        balance["warmth"] = (input.current["warmth"] ?: 0).toDouble()
        balance["tint"] = (input.current["tint"] ?: 0).toDouble()
        if ("warmth" in sliders || "tint" in sliders) whiteBalance(m, input.primaries, balance)
        early(EARLY.associateWith { raw[it] ?: balance.getValue(it) })

        // c. Contrast: the spread between the quartiles, in stops, to spreadTarget.
        val q1 = max(ys.percentile(25.0, gain), 1e-6)
        val q3 = max(ys.percentile(75.0, gain), 1e-6)
        raw["contrast"] = clamp(num("contrastGain") * (num("spreadTarget") - log2(q3 / q1)), -num("maxContrast"), num("maxContrast"))

        // d. Highlights: pull the bright end down when it comes close to white (not for a gain map's base image).
        val h = ys.percentile(99.0, gain)
        val hiStart = num("hiStart")
        raw["highlights"] = if (!input.gainMap && h > hiStart) {
            clamp(-100.0 * num("hiGain") * (h - hiStart) / (1.0 - hiStart), -num("maxHighlights"), 0.0)
        } else {
            0.0
        }

        // e. Shadows: the gain an exposure fusion of three exposures gives the darkest pixels, through the table.
        // Only worked out when Auto sets Shadows: no other value depends on it, and the fusion is costly.
        val table = (a["shadowsTable"] as List<*>?).orEmpty().map { r -> (r as List<*>).map { (it as Number).toDouble() } }
        raw["shadows"] = if ("shadows" in sliders && table.isNotEmpty()) {
            clamp(interp(fusionGain(y, m.width, m.height, ev), table.map { it[0] }, table.map { it[1] }), 0.0, num("maxShadows"))
        } else {
            0.0
        }

        // f. Vibrance and Saturation: the mean Oklab chroma of the mid tones to chromaTarget.
        midChroma.finish()
        var chromaSum = 0.0
        var chromaCount = 0
        for (c in chromas) {
            if (c != NO_CHROMA) {
                chromaSum += c
                chromaCount++
            }
        }
        val chroma = if (chromaCount > 0) chromaSum / chromaCount else num("chromaTarget")
        raw["vibrance"] = clamp(num("vibGain") * (num("chromaTarget") - chroma), 0.0, num("maxVibrance"))
        raw["saturation"] = clamp(num("satGain") * (num("chromaTarget") - chroma), -30.0, 30.0)

        // g. Brilliance: only for a wide spread between the 5th and 95th percentile. Brightness stays.
        val d = log2(max(ys.percentile(95.0), 1e-6) / max(ys.percentile(5.0), 1e-6))
        raw["brilliance"] = clamp(num("brilGain") * max(0.0, d - num("brilSpread")), 0.0, num("maxBrilliance"))
        raw["brightness"] = 0.0

        // h. Warmth and Tint, as worked out above.
        raw["warmth"] = balance.getValue("warmth")
        raw["tint"] = balance.getValue("tint")
        return raw
    }

    /**
     * The Oklab chroma of the pixels [from] until [until] into [out]: of those whose exposed luminance ([y] times
     * [gain]) lies in [lo]..[hi]; the others get [NO_CHROMA].
     */
    private fun chromaInto(
        out: DoubleArray, from: Int, until: Int, m: Pixels, y: DoubleArray, gain: Double, lo: Double, hi: Double, p3: Boolean,
    ) {
        val lab = DoubleArray(3)
        val rgba = m.rgba
        for (i in from until until) {
            val ye = y[i] * gain
            if (ye >= lo && ye <= hi) {
                var r = rgba[i * 4].toDouble() * gain
                var g = rgba[i * 4 + 1].toDouble() * gain
                var b = rgba[i * 4 + 2].toDouble() * gain
                if (p3) {
                    val m3 = P3_TO_SRGB
                    val sr = m3[0][0] * r + m3[0][1] * g + m3[0][2] * b
                    val sg = m3[1][0] * r + m3[1][1] * g + m3[1][2] * b
                    val sb = m3[2][0] * r + m3[2][1] * g + m3[2][2] * b
                    r = sr; g = sg; b = sb
                }
                oklabInto(clamp(r, 0.0, 1.0), clamp(g, 0.0, 1.0), clamp(b, 0.0, 1.0), lab)
                out[i] = norm(lab[1], lab[2])
            } else {
                out[i] = NO_CHROMA
            }
        }
    }

    private fun whiteBalance(m: Pixels, primaries: Primaries, raw: MutableMap<String, Double>) {
        val luma = luma(primaries)
        val small = blockMeanRgb(m.rgba, m.width, m.height, WB_EDGE)
        var n = 0
        val sel = DoubleArray(small.size)
        for (i in 0 until small.size / 3) {
            val r = small[i * 3]
            val g = small[i * 3 + 1]
            val b = small[i * 3 + 2]
            if (r * luma[0] + g * luma[1] + b * luma[2] > 0.02 && max(r, max(g, b)) < 0.95) {
                sel[n * 3] = r
                sel[n * 3 + 1] = g
                sel[n * 3 + 2] = b
                n++
            }
        }
        if (n == 0) return
        val p = num("wbP")
        val e = light(sel, n, p)
        val free = listOf("warmth", "tint").filter { it in sliders }
        val (warmth, tint, cast) = wbSliders(sel, n, primaries, free)
        val le = oklab(toSrgb(e, primaries).map { max(it, 0.0) }.toDoubleArray())
        val castAngle = Math.toDegrees(atan2(le[2], le[1]))
        val domChroma = num("domChroma")
        val domDeg = num("domDeg")
        val c = DoubleArray(3)
        val lab = DoubleArray(3)
        var hits = 0
        for (i in 0 until n) {
            c[0] = sel[i * 3]
            c[1] = sel[i * 3 + 1]
            c[2] = sel[i * 3 + 2]
            val s = toSrgb(c, primaries)
            oklabInto(max(s[0], 0.0), max(s[1], 0.0), max(s[2], 0.0), lab)
            val angle = Math.toDegrees(atan2(lab[2], lab[1]))
            val diff = abs((angle - castAngle + 180.0).mod(360.0) - 180.0)
            if (norm(lab[1], lab[2]) > domChroma && diff <= domDeg) hits++
        }
        val dominant = hits.toDouble() / n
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
    private fun protectExposure(start: Double, m: Pixels, ys: Ranks): Double {
        if (start <= 0) return start
        var ev = start
        val p99 = ys.percentile(99.0)
        ev = min(ev, if (p99 > 0) max(0.0, log2(guard("p99Limit") / p99)) else ev)
        val code = guard("clipCode")
        val base = m.clipped(code)
        repeat(12) {
            if (clippedShare(m.top, 2.0.pow(ev), code) - base <= guard("maxClipIncrease")) return ev
            ev /= 2.0
        }
        return ev
    }

    // -- methods C and Rich -----------------------------------------------------------------------------

    /** What the models read from the measure image: L* at the percentiles 25, 50 and 75, the means of a* and b*
     *  and the mean chroma. */
    private class LabStatistics(val quartiles: DoubleArray, val a: Double, val b: Double, val chroma: Double) {
        /** The feature of that name, as a block's `features.names` says it. */
        fun named(name: String): Double = when (name) {
            "L25" -> quartiles[0]
            "L50" -> quartiles[1]
            "L75" -> quartiles[2]
            "a" -> a
            "b" -> b
            "chroma" -> chroma
            else -> error("unknown feature \"$name\"")
        }
    }

    private fun labStatistics(m: Pixels, primaries: Primaries): LabStatistics {
        val n = m.width * m.height
        val lightness = DoubleArray(n)
        val a = DoubleArray(n)
        val b = DoubleArray(n)
        val chroma = DoubleArray(n)
        slices(n) { from, until -> labInto(lightness, a, b, chroma, from, until, m.rgba, primaries) }
        val ranks = doubleArrayOf(25.0, 50.0, 75.0)
        val ls = Ranks(lightness, ranks)
        return LabStatistics(DoubleArray(ranks.size) { ls.percentile(ranks[it]) }, a.sum() / n, b.sum() / n, chroma.sum() / n)
    }

    /** One recipe of slider values, its light and its colour part each scaled by a strength read from the picture. */
    private fun rulesC(m: Pixels, primaries: Primaries, early: (Map<String, Double>) -> Unit): LinkedHashMap<String, Double> {
        val s = labStatistics(m, primaries)
        val top = (own["maxStrength"] as Number).toDouble()
        val light = clamp(linear(own["light"] as Map<*, *>, own["light"] as Map<*, *>, s.quartiles), 0.0, top)
        val colour = clamp(linear(own["colour"] as Map<*, *>, own["colour"] as Map<*, *>, doubleArrayOf(s.quartiles[1], s.chroma)), 0.0, top)
        val raw = LinkedHashMap<String, Double>()
        for ((name, value) in own["recipe"] as Map<*, *>) {
            val key = name as String
            val factor = if (key in LIGHT_KEYS) light else if (key in COLOUR_KEYS) colour else 1.0
            raw[key] = clamp((value as Number).toDouble() * factor, -100.0, 100.0)
        }
        early(EARLY.associateWith { raw[it] ?: 0.0 })
        return raw
    }

    /** A linear model per slider on the features the block names, each held to its range. */
    private fun rulesRich(m: Pixels, primaries: Primaries, early: (Map<String, Double>) -> Unit): LinkedHashMap<String, Double> {
        // A block that names no features has those of "rich": the three L* percentiles.
        val names = (own["features"] as Map<*, *>)["names"] as List<*>? ?: QUARTILES
        val statistics = labStatistics(m, primaries)
        val features = DoubleArray(names.size) { statistics.named(names[it] as String) }
        val raw = LinkedHashMap<String, Double>()
        for ((name, model) in own["models"] as Map<*, *>) {
            val (lo, hi) = numbers(model as Map<*, *>, "range")
            raw[name as String] = clamp(linear(model, own["features"] as Map<*, *>, features), lo, hi)
        }
        early(EARLY.associateWith { raw[it] ?: 0.0 })
        return raw
    }

    private fun numbers(block: Map<*, *>, key: String) = (block[key] as List<*>).map { (it as Number).toDouble() }

    /** The linear [model] (weights, intercept) on [features], centred and scaled by the mean and std of [scale]. */
    private fun linear(model: Map<*, *>, scale: Map<*, *>, features: DoubleArray): Double {
        val mean = numbers(scale, "mean")
        val std = numbers(scale, "std")
        val weights = numbers(model, "weights")
        var x = (model["intercept"] as Number).toDouble()
        for (i in features.indices) x += weights[i] * ((features[i] - mean[i]) / std[i])
        return x
    }

    /** L*, a*, b* and the chroma of the pixels [from] until [until] in CIELAB (D65), as bench/auto/colour.py. */
    private fun labInto(
        lightness: DoubleArray, a: DoubleArray, b: DoubleArray, chroma: DoubleArray, from: Int, until: Int,
        rgba: FloatArray, primaries: Primaries,
    ) {
        val m = if (primaries == Primaries.DISPLAY_P3) P3_TO_XYZ else SRGB_TO_XYZ
        val (m0, m1, m2) = m
        for (i in from until until) {
            val r = max(rgba[i * 4].toDouble(), 0.0)
            val g = max(rgba[i * 4 + 1].toDouble(), 0.0)
            val bl = max(rgba[i * 4 + 2].toDouble(), 0.0)
            val fx = labCurve((m0[0] * r + m0[1] * g + m0[2] * bl) / WHITE_D65[0])
            val fy = labCurve((m1[0] * r + m1[1] * g + m1[2] * bl) / WHITE_D65[1])
            val fz = labCurve((m2[0] * r + m2[1] * g + m2[2] * bl) / WHITE_D65[2])
            lightness[i] = 116.0 * fy - 16.0
            a[i] = 500.0 * (fx - fy)
            b[i] = 200.0 * (fy - fz)
            chroma[i] = norm(a[i], b[i])
        }
    }

    // -- the highlight limit of every method ------------------------------------------------------------

    /** While the values let the share of clipped pixels grow by more than maxClipIncrease, or a raised exposure
     *  ends with the 99th percentile above p99Limit, every value except a darkening one shrinks by CLIP_SHRINK;
     *  after CLIP_STEPS rounds those values are 0. In the first `lightFirst` rounds (0 when the block has none) only
     *  the values in LIGHT shrink, so that the colours stay. For methods C and Rich, whatever the exposure, the result is too
     *  bright when its 99th percentile lies above p99Limit and above that of the image without Auto. */
    private fun protectClipping(
        measure: (Map<String, Int>) -> MeasureImage,
        base: Map<String, Int>,
        first: Pixels,
        start: LinkedHashMap<String, Double>,
        primaries: Primaries,
    ): LinkedHashMap<String, Double> {
        val code = guard("clipCode")
        val luma = luma(primaries)
        // [first] is the measure image of [base]: the one the rules were computed from.
        val before = first.clipped(code)
        val startP99 = if (method != "a") percentile(first.luminance(luma), 99.0) else null
        val lightFirst = (protect["lightFirst"] as Number?)?.toInt() ?: 0
        val raw = LinkedHashMap(start)
        for (step in 0..CLIP_STEPS) {
            val values = raw.filter { (k, v) -> k in sliders && rnd(v) != 0 }.mapValues { rnd(it.value) }
            // No value left: this is the image of [base] again.
            val px = if (values.isEmpty()) first else Pixels(measure(base + values))
            val tooBright = if (startP99 != null) {
                val p99 = percentile(px.luminance(luma), 99.0)
                p99 > guard("p99Limit") && p99 > startP99
            } else {
                (values["exposure"] ?: 0) > 0 && percentile(px.luminance(luma), 99.0) > guard("p99Limit")
            }
            if (px.clipped(code) - before <= guard("maxClipIncrease") && !tooBright) break
            for (key in raw.keys.toList()) {
                val v = raw.getValue(key)
                if (key in DARKENING && v < 0 || key !in LIGHT && step < lightFirst) continue
                raw[key] = if (step == CLIP_STEPS - 1) 0.0 else v * CLIP_SHRINK
            }
        }
        return raw
    }

    // -- Warmth and Tint --------------------------------------------------------------------------------

    /** Warmth and Tint that make the light of [pixels] neutral, times wbStrength, and the length of the cast.
     *  Newton steps on the shift of exposure.frag; with only one of them [free], Gauss-Newton along that slider. */
    private fun wbSliders(pixels: DoubleArray, n: Int, primaries: Primaries, free: List<String>): Triple<Double, Double, Double> {
        val p = num("wbP")
        val c = DoubleArray(n * 3)
        val one = DoubleArray(3)
        for (i in 0 until n) {
            one[0] = pixels[i * 3]
            one[1] = pixels[i * 3 + 1]
            one[2] = pixels[i * 3 + 2]
            val s = toSrgb(one, primaries)
            c[i * 3] = s[0]
            c[i * 3 + 1] = s[1]
            c[i * 3 + 2] = s[2]
        }
        val iq0 = iq(light(c, n, p)).first
        var sumW = 0.0
        for (i in 0 until n) {
            one[0] = c[i * 3]
            one[1] = c[i * 3 + 1]
            one[2] = c[i * 3 + 2]
            sumW += iq(one).second
        }
        val meanW = sumW / n
        val cast = hypot(iq0[0], iq0[1])
        if (meanW <= 0) return Triple(0.0, 0.0, cast)

        val tinted = WarmthTint(c, n)
        val shifted = DoubleArray(3)
        fun residual(shift: DoubleArray): DoubleArray {
            // light() of every pixel after warmthTint, summed as it goes: the same sums in the same order.
            var s0 = 0.0
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until n) {
                tinted.apply(i, shift, shifted)
                s0 += power(max(shifted[0], 0.0), p)
                s1 += power(max(shifted[1], 0.0), p)
                s2 += power(max(shifted[2], 0.0), p)
            }
            return iq(doubleArrayOf((s0 / n).pow(1.0 / p), (s1 / n).pow(1.0 / p), (s2 / n).pow(1.0 / p))).first
        }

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
        /** The blocks of `auto.json` this class computes: each by its own rules. */
        val METHODS = setOf("a", "c", "rich")

        /** The features of a block `rich` that names none. */
        val QUARTILES = listOf("L25", "L50", "L75")

        const val SHADOW_EDGE = 128
        const val WB_EDGE = 128
        const val WB_STEPS = 6
        const val CLIP_STEPS = 8
        const val CLIP_SHRINK = 0.7

        /** The sliders whose values the rules know first and hand to the hint of [compute]: those the renderer
         *  applies before it averages the photo to the measure image. */
        val EARLY = listOf("exposure", "black_point", "warmth", "tint")

        /** How many threads help the caller's with the loops per pixel, into how many slices such a loop is cut at
         *  most, and how few pixels are not worth a slice of their own. */
        val HELPERS = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
        const val SLICES = 12
        const val SLICE_MIN = 8192

        /** In the place of a chroma: the pixel is not a mid tone. A chroma is a length and never negative. */
        const val NO_CHROMA = -1.0

        /** Values that only darken the bright end, when negative: the protection leaves them as they are. */
        val DARKENING = setOf("exposure", "brightness", "highlights")

        /** The values that shrink alone in the first `lightFirst` rounds of the highlight limit. */
        val LIGHT = setOf("exposure", "highlights", "shadows", "contrast")

        /** The sliders the light and the colour strength of method C scale; the others of its recipe are fixed. */
        val LIGHT_KEYS = setOf("brilliance", "brightness", "contrast", "highlights", "shadows", "black_point")
        val COLOUR_KEYS = setOf("saturation", "vibrance")

        // Linear RGB to CIE XYZ (D65), the numbers of bench/auto/colour.py.
        val SRGB_TO_XYZ = arrayOf(
            doubleArrayOf(0.4123907992659593, 0.35758433938387796, 0.18048078840183435),
            doubleArrayOf(0.21263900587151024, 0.7151686787677559, 0.07219231536073374),
            doubleArrayOf(0.01933081871559182, 0.11919477979462596, 0.950532152249661),
        )
        val P3_TO_XYZ = arrayOf(
            doubleArrayOf(0.486570948648216, 0.26566769316909306, 0.1982172852343625),
            doubleArrayOf(0.2289745640697487, 0.6917385218365063, 0.079286914093745),
            doubleArrayOf(-3.9720755169334855e-17, 0.04511338185890263, 1.043944368900976),
        )
        val WHITE_D65 = DoubleArray(3) { SRGB_TO_XYZ[it].sum() }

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

        /** The curve of CIELAB. */
        fun labCurve(t: Double) = if (t > 216.0 / 24389.0) cbrt(t) else (24389.0 / 27.0 * t + 16.0) / 116.0

        fun log2(x: Double) = ln(x) / ln(2.0)

        fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1]

        // The hot loops avoid hypot and pow: the plain forms differ only in the last bits, far below the 1e-9 that
        // auto-check.json allows, and run several times faster on the phone.

        /** The length of (a, b); hypot guards against overflow, which values of at most a few units never reach. */
        fun norm(a: Double, b: Double) = sqrt(a * a + b * b)

        fun fourth(x: Double): Double {
            val x2 = x * x
            return x2 * x2
        }

        /** x^p, with the shades-of-grey exponent 6 as products. */
        fun power(x: Double, p: Double): Double = if (p == 6.0) {
            val x2 = x * x
            x2 * x2 * x2
        } else {
            x.pow(p)
        }

        fun mul(m: Array<DoubleArray>, v: DoubleArray) =
            DoubleArray(3) { m[it][0] * v[0] + m[it][1] * v[1] + m[it][2] * v[2] }

        fun toSrgb(c: DoubleArray, p: Primaries) = if (p == Primaries.DISPLAY_P3) mul(P3_TO_SRGB, c) else c

        fun oklab(c: DoubleArray): DoubleArray {
            val lms = mul(OKLAB_M1, c)
            return mul(OKLAB_M2, DoubleArray(3) { cbrt(lms[it]) })
        }

        /** [oklab] of (r, g, b) into [out], without allocating: the same products in the same order. */
        fun oklabInto(r: Double, g: Double, b: Double, out: DoubleArray) {
            val m1 = OKLAB_M1
            val l = cbrt(m1[0][0] * r + m1[0][1] * g + m1[0][2] * b)
            val m = cbrt(m1[1][0] * r + m1[1][1] * g + m1[1][2] * b)
            val s = cbrt(m1[2][0] * r + m1[2][1] * g + m1[2][2] * b)
            val m2 = OKLAB_M2
            out[0] = m2[0][0] * l + m2[0][1] * m + m2[0][2] * s
            out[1] = m2[1][0] * l + m2[1][1] * m + m2[1][2] * s
            out[2] = m2[2][0] * l + m2[2][1] * m + m2[2][2] * s
        }

        /** Percentile with linear interpolation between the sorted neighbours, as numpy.percentile. */
        fun percentile(values: DoubleArray, q: Double): Double = Ranks(values, doubleArrayOf(q)).percentile(q)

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

        /**
         * [blockMean] of the three colour channels of [rgba] (four floats per pixel), three values per block: the
         * same sums in the same order as on the colours in double precision, without making that copy first.
         */
        fun blockMeanRgb(rgba: FloatArray, width: Int, height: Int, edge: Int): DoubleArray {
            val f = max(1, ceil(max(width, height).toDouble() / edge).toInt())
            val ow = (width + f - 1) / f
            val oh = (height + f - 1) / f
            val out = DoubleArray(ow * oh * 3)
            for (by in 0 until oh) for (bx in 0 until ow) {
                var s0 = 0.0
                var s1 = 0.0
                var s2 = 0.0
                var count = 0
                val xEnd = min(width, bx * f + f)
                for (yy in by * f until min(height, by * f + f)) {
                    var i = (yy * width + bx * f) * 4
                    for (xx in bx * f until xEnd) {
                        s0 += rgba[i].toDouble()
                        s1 += rgba[i + 1].toDouble()
                        s2 += rgba[i + 2].toDouble()
                        i += 4
                        count++
                    }
                }
                // With a factor of 1 the count is 1 and the division changes nothing, as in blockMean.
                val o = (by * ow + bx) * 3
                out[o] = s0 / count.toDouble()
                out[o + 1] = s1 / count.toDouble()
                out[o + 2] = s2 / count.toDouble()
            }
            return out
        }

        fun srgbEncode(x: Double): Double {
            val lin = clamp(x, 0.0, 1.0)
            return if (lin <= 0.0031308) lin * 12.92 else 1.055 * lin.pow(1 / 2.4) - 0.055
        }

        fun srgbDecode(enc: Double): Double = if (enc <= 0.04045) enc / 12.92 else ((enc + 0.055) / 1.055).pow(2.4)

        /**
         * Share of pixels whose largest channel ([top], one value per pixel), times [gain], reaches [code] once
         * encoded. A positive gain keeps the order, so max(r g, g g, b g) is max(r, g, b) g. The encoding is only
         * evaluated near the threshold; far from it the comparison in linear light gives the same answer.
         */
        fun clippedShare(top: DoubleArray, gain: Double, code: Double): Double {
            val limit = code - 0.5
            val linear = srgbDecode(limit / 255.0)
            val above = linear * (1.0 + 1e-6)
            val below = linear * (1.0 - 1e-6)
            val exactOnly = !(linear > 0.0 && linear < 1.0)
            var n = 0
            for (t in top) {
                val v = t * gain
                if (exactOnly || (v < above && v > below)) {
                    if (srgbEncode(v) * 255.0 >= limit) n++
                } else if (v >= above) {
                    n++
                }
            }
            return n.toDouble() / top.size
        }

        /** Shades of grey: the colour of the light as the Minkowski p-mean of every channel of [n] pixels in [c]. */
        fun light(c: DoubleArray, n: Int, p: Double) = DoubleArray(3) { ch ->
            var sum = 0.0
            for (i in 0 until n) sum += power(max(c[i * 3 + ch], 0.0), p)
            (sum / n).pow(1.0 / p)
        }

        /** I, Q and the weight chroma^0.4 of a linear sRGB colour, as warmthTint in exposure.frag sees them. */
        fun iq(c: DoubleArray): Pair<DoubleArray, Double> {
            val q = mul(WB_PRIMARIES, c).map { clamp(it, 0.0, 1.0) }.toDoubleArray()
            val yiq = mul(YIQ, DoubleArray(3) { sqrt(sqrt(q[it])) })
            val chroma = min(1.0, 2.0 * hypot(yiq[1], yiq[2]))
            return doubleArrayOf(yiq[1], yiq[2]) to (if (chroma > 0) max(chroma, 1e-300).pow(0.4) else 0.0)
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

    /**
     * warmthTint of exposure.frag on [n] linear sRGB colours ([c], three values each): I and Q of the fourth root
     * move by w · shift. What does not depend on the shift (Y, I, Q, the weight w and what the clip to 0..1 cut off)
     * is computed once per colour, so each Newton step only shifts and converts back.
     */
    private class WarmthTint(c: DoubleArray, n: Int) {
        private val pre = DoubleArray(n * 7)

        init {
            val wp = WB_PRIMARIES
            val y = YIQ
            for (i in 0 until n) {
                val r = c[i * 3]
                val g = c[i * 3 + 1]
                val b = c[i * 3 + 2]
                val q0 = wp[0][0] * r + wp[0][1] * g + wp[0][2] * b
                val q1 = wp[1][0] * r + wp[1][1] * g + wp[1][2] * b
                val q2 = wp[2][0] * r + wp[2][1] * g + wp[2][2] * b
                val k0 = clamp(q0, 0.0, 1.0)
                val k1 = clamp(q1, 0.0, 1.0)
                val k2 = clamp(q2, 0.0, 1.0)
                val f0 = sqrt(sqrt(k0))
                val f1 = sqrt(sqrt(k1))
                val f2 = sqrt(sqrt(k2))
                val yi = y[1][0] * f0 + y[1][1] * f1 + y[1][2] * f2
                val yq = y[2][0] * f0 + y[2][1] * f1 + y[2][2] * f2
                val chroma = min(1.0, 2.0 * norm(yi, yq))
                val o = i * 7
                pre[o] = y[0][0] * f0 + y[0][1] * f1 + y[0][2] * f2
                pre[o + 1] = yi
                pre[o + 2] = yq
                pre[o + 3] = if (chroma > 0) max(chroma, 1e-300).pow(0.4) else 0.0
                pre[o + 4] = q0 - k0
                pre[o + 5] = q1 - k1
                pre[o + 6] = q2 - k2
            }
        }

        /** Colour [i] after the shift, into [out]. */
        fun apply(i: Int, shift: DoubleArray, out: DoubleArray) {
            val o = i * 7
            val yy = pre[o]
            val w = pre[o + 3]
            val yi = pre[o + 1] + w * shift[0]
            val yq = pre[o + 2] + w * shift[1]
            val yv = YIQ_INV
            val a0 = fourth(max(yv[0][0] * yy + yv[0][1] * yi + yv[0][2] * yq, 0.0)) + pre[o + 4]
            val a1 = fourth(max(yv[1][0] * yy + yv[1][1] * yi + yv[1][2] * yq, 0.0)) + pre[o + 5]
            val a2 = fourth(max(yv[2][0] * yy + yv[2][1] * yi + yv[2][2] * yq, 0.0)) + pre[o + 6]
            val inv = WB_PRIMARIES_INV
            out[0] = inv[0][0] * a0 + inv[0][1] * a1 + inv[0][2] * a2
            out[1] = inv[1][0] * a0 + inv[1][1] * a1 + inv[1][2] * a2
            out[2] = inv[2][0] * a0 + inv[2][1] * a1 + inv[2][2] * a2
        }
    }

    /**
     * The percentiles [qs] of [values] with linear interpolation between the sorted neighbours, as numpy.percentile,
     * without sorting everything. The values are counted into buckets of equal width first (a larger value never
     * lands in a lower bucket), so only the few buckets that hold a wanted rank are searched, by a quickselect.
     * Either way the result is the value a full sort puts at that rank.
     */
    private class Ranks(values: DoubleArray, qs: DoubleArray) {
        private val n = values.size
        private val at = HashMap<Int, Double>()

        init {
            val ranks = qs.flatMap { q -> neighbours(q).toList() }.distinct().sorted().toIntArray()
            if (n < BUCKET_MIN || !viaBuckets(values, ranks)) {
                val a = values.copyOf()
                select(a, 0, n - 1, ranks, 0, ranks.size)
                for (k in ranks) at[k] = a[k]
            }
        }

        /** Fills [at] for [ranks] (ascending) through the buckets; false when the values do not span a finite range. */
        private fun viaBuckets(values: DoubleArray, ranks: IntArray): Boolean {
            var lo = Double.POSITIVE_INFINITY
            var hi = Double.NEGATIVE_INFINITY
            for (v in values) {
                if (v != v) return false // NaN has no place in an order
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
            val scale = BUCKETS / (hi - lo)
            if (!(hi > lo) || scale.isInfinite() || scale.isNaN() || scale == 0.0) return false
            // Subtracting lo, scaling and cutting off the fraction keep the order, so bucket b holds only values
            // that are at least as large as every value of the buckets below it.
            val counts = IntArray(BUCKETS + 1)
            for (v in values) counts[min(BUCKETS - 1, ((v - lo) * scale).toInt()) + 1]++
            for (b in 0 until BUCKETS) counts[b + 1] += counts[b] // counts[b]: how many values lie below bucket b
            // The buckets of the ranks, each with a piece of `found` to collect its values in.
            val cursor = IntArray(BUCKETS) { -1 }
            val start = IntArray(ranks.size)
            val end = IntArray(ranks.size)
            val position = IntArray(ranks.size)
            var size = 0
            var b = 0
            for (r in ranks.indices) {
                while (counts[b + 1] <= ranks[r]) b++
                if (cursor[b] < 0) {
                    cursor[b] = size
                    size += counts[b + 1] - counts[b]
                }
                start[r] = cursor[b]
                end[r] = start[r] + counts[b + 1] - counts[b]
                position[r] = start[r] + ranks[r] - counts[b]
            }
            val found = DoubleArray(size)
            for (v in values) {
                val bucket = min(BUCKETS - 1, ((v - lo) * scale).toInt())
                val c = cursor[bucket]
                if (c >= 0) {
                    found[c] = v
                    cursor[bucket] = c + 1
                }
            }
            // Each piece on its own: the ranks of one bucket are neighbours.
            var r0 = 0
            while (r0 < ranks.size) {
                var r1 = r0 + 1
                while (r1 < ranks.size && start[r1] == start[r0]) r1++
                select(found, start[r0], end[r0] - 1, position, r0, r1)
                for (r in r0 until r1) at[ranks[r]] = found[position[r]]
                r0 = r1
            }
            return true
        }

        private fun neighbours(q: Double): Pair<Int, Int> {
            val below = floor((n - 1) * (q / 100.0)).toInt()
            return below.coerceIn(0, n - 1) to (below + 1).coerceIn(0, n - 1)
        }

        /** The percentile [q] (one of qs) of the values times [gain] > 0, which keeps their order. */
        fun percentile(q: Double, gain: Double = 1.0): Double {
            val index = (n - 1) * (q / 100.0)
            val below = floor(index)
            val gamma = index - below
            val (i, j) = neighbours(q)
            val lo = at.getValue(i) * gain
            val hi = at.getValue(j) * gain
            val diff = hi - lo
            return if (gamma >= 0.5) hi - diff * (1 - gamma) else lo + diff * gamma
        }

        private companion object {
            /** How many buckets the values are counted into, and below how many values a plain quickselect is used. */
            const val BUCKETS = 2048
            const val BUCKET_MIN = 4096

            /**
             * Moves the k-th smallest of a[lo..hi] to a[k] for every k of ranks[rFrom until rTo] (ascending, all
             * within lo..hi): one partition serves every rank, and only the parts that hold a rank are split further.
             */
            fun select(a: DoubleArray, from: Int, to: Int, ranks: IntArray, rFrom: Int, rTo: Int) {
                var lo = from
                var hi = to
                var r0 = rFrom
                var r1 = rTo
                while (hi > lo && r1 > r0) {
                    val mid = (lo + hi) ushr 1
                    // Median of three as the pivot, moved to a[lo].
                    if (a[mid] < a[lo]) swap(a, mid, lo)
                    if (a[hi] < a[lo]) swap(a, hi, lo)
                    if (a[hi] < a[mid]) swap(a, hi, mid)
                    swap(a, lo, mid)
                    val pivot = a[lo]
                    var i = lo
                    var j = hi + 1
                    while (true) {
                        do i++ while (i <= hi && a[i] < pivot)
                        do j-- while (a[j] > pivot)
                        if (i >= j) break
                        swap(a, i, j)
                    }
                    swap(a, lo, j)
                    // Ranks below j go left, above j right; j itself holds its value now.
                    var split = r0
                    while (split < r1 && ranks[split] < j) split++
                    var right = split
                    while (right < r1 && ranks[right] == j) right++
                    if (split - r0 < r1 - right) {
                        select(a, lo, j - 1, ranks, r0, split)
                        lo = j + 1
                        r0 = right
                    } else {
                        select(a, j + 1, hi, ranks, right, r1)
                        hi = j - 1
                        r1 = split
                    }
                }
            }

            fun swap(a: DoubleArray, i: Int, j: Int) {
                val t = a[i]
                a[i] = a[j]
                a[j] = t
            }
        }
    }

    /**
     * A measure image as the rules read it: the colours stay the floats of [rgba] (four per pixel) and are widened
     * where they are used; the largest channel per pixel ([top]) and the share of clipped pixels are made on first
     * use and kept, because the rules and the clip protection both ask for them. Use it from one thread.
     */
    private inner class Pixels(image: MeasureImage) {
        val width = image.width
        val height = image.height
        val rgba: FloatArray = image.rgba

        val top: DoubleArray by lazy(LazyThreadSafetyMode.NONE) {
            val src = rgba
            val out = DoubleArray(width * height)
            slices(out.size) { from, until ->
                var j = from * 4
                for (i in from until until) {
                    out[i] = max(src[j].toDouble(), max(src[j + 1].toDouble(), src[j + 2].toDouble()))
                    j += 4
                }
            }
            out
        }

        private var clippedCode = Double.NaN
        private var share = 0.0

        /** [clippedShare] of this image as it is (gain 1) for [code]; computed once per code. */
        fun clipped(code: Double): Double {
            if (clippedCode != code) {
                share = clippedShare(top, 1.0, code)
                clippedCode = code
            }
            return share
        }

        fun luminance(luma: DoubleArray): DoubleArray {
            val src = rgba
            val l0 = luma[0]
            val l1 = luma[1]
            val l2 = luma[2]
            val out = DoubleArray(width * height)
            slices(out.size) { from, until ->
                var j = from * 4
                for (i in from until until) {
                    out[i] = src[j].toDouble() * l0 + src[j + 1].toDouble() * l1 + src[j + 2].toDouble() * l2
                    j += 4
                }
            }
            return out
        }
    }
}
