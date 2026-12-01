// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * "Optimal" never writes a file larger than the original (PLAN 6.7, entry pvt-dm6). When the first
 * encode is too large, [fit] finds the highest quality whose file still fits. Pure logic, so it runs as
 * a JVM test; [Codec.export] supplies the encoder.
 */
object SizeCap {
    /** JPEG quality under which the loss starts to show; going below it is reported, not hidden. */
    const val VISIBLE_FLOOR: Int = 75

    /** Most encodes one search may spend; each is a full-size encode on the phone. */
    const val MAX_ATTEMPTS: Int = 8

    /** Typical change of ln(size) per quality step of JPEG and lossy WebP, for the first guess only. */
    private const val LN_SIZE_PER_STEP = 0.045

    /** One encode: its quality and what the encoder returned. */
    class Attempt<T>(val quality: Int, val result: T, val bytes: Long)

    /**
     * The outcome of [fit]. [best] is the highest quality that fits, or when nothing fits the smallest file
     * tried, with [withinLimit] false.
     */
    class Fit<T>(val best: Attempt<T>, val withinLimit: Boolean, val attempts: Int) {
        /** The quality went under [VISIBLE_FLOOR] to stay within the limit. */
        val belowFloor: Boolean get() = best.quality < VISIBLE_FLOOR
    }

    /**
     * Searches the highest quality in `1 until start` whose file is at most [limit] bytes. [firstBytes] is the
     * size of the encode at [start] that was too large. [encode] runs one encode at a quality and [sizeOf] gives
     * its size; sizes are assumed to grow with quality. Regula falsi on ln(size) between a quality that fits and
     * one that does not, so a search costs about three to five encodes instead of seven.
     */
    fun <T> fit(limit: Long, start: Int, firstBytes: Long, encode: (Int) -> T, sizeOf: (T) -> Long): Fit<T> {
        require(limit > 0 && start in 2..100 && firstBytes > limit)
        var tooBig = start to firstBytes // lowest known quality that does not fit
        var fits: Attempt<T>? = null // highest known quality that fits
        var smallest: Attempt<T>? = null
        var attempts = 0
        var next = (start - ceil(ln(firstBytes.toDouble() / limit) / LN_SIZE_PER_STEP).toInt()).coerceIn(1, start - 1)
        while (attempts < MAX_ATTEMPTS) {
            val result = encode(next)
            val a = Attempt(next, result, sizeOf(result))
            attempts++
            if (smallest == null || a.bytes < smallest.bytes) smallest = a
            if (a.bytes <= limit) {
                if (fits == null || a.quality > fits.quality) fits = a
            } else if (a.quality < tooBig.first) {
                tooBig = a.quality to a.bytes
            }
            val low = fits
            if (low != null && tooBig.first - low.quality <= 1) break
            if (low == null && next == 1) break
            next = if (low == null) {
                // Nothing fits yet: step down by the same rule, at least one step, and reach 1 in the last attempt.
                val guess = next - ceil(ln(a.bytes.toDouble() / limit) / LN_SIZE_PER_STEP).toInt()
                (if (attempts >= MAX_ATTEMPTS - 1) 1 else guess).coerceIn(1, next - 1)
            } else {
                interpolate(limit, low, tooBig)
            }
        }
        val best = fits ?: smallest!!
        return Fit(best, fits != null, attempts)
    }

    /** A quality strictly between the two known ones, found by interpolating ln(size) towards [limit]. */
    private fun <T> interpolate(limit: Long, low: Attempt<T>, high: Pair<Int, Long>): Int {
        val (hq, hb) = high
        val span = ln(hb.toDouble()) - ln(low.bytes.toDouble())
        val t = if (span <= 0.0) 0.5 else (ln(limit.toDouble()) - ln(low.bytes.toDouble())) / span
        return (low.quality + t * (hq - low.quality)).roundToInt().coerceIn(low.quality + 1, hq - 1)
    }
}
