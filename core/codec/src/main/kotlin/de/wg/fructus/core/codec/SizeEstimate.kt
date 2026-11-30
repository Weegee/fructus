// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** A rectangle in image pixels, right and bottom exclusive. */
data class Region(val left: Int, val top: Int, val width: Int, val height: Int) {
    val area: Long get() = width.toLong() * height
}

/**
 * Estimates the encoded file size from full-resolution sample regions: the regions are encoded,
 * their bytes per pixel scaled to the whole image, plus the fixed overhead (headers, metadata).
 */
object SizeEstimate {
    /** Edge of one sample region in pixels. */
    const val SAMPLE_EDGE: Int = 512

    /**
     * Up to [count] sample regions on an even grid over a [width] x [height] image. Small
     * images get one region covering everything.
     */
    fun sampleRegions(width: Int, height: Int, count: Int = 6, edge: Int = SAMPLE_EDGE): List<Region> {
        require(width > 0 && height > 0 && count > 0)
        if (width.toLong() * height <= edge.toLong() * edge * count) {
            return listOf(Region(0, 0, width, height))
        }
        val w = min(edge, width)
        val h = min(edge, height)
        val cols = max(1, minOf(count, (count * width / (width + height).toDouble()).roundToLong().toInt()))
        val rows = max(1, (count + cols - 1) / cols)
        return buildList {
            for (r in 0 until rows) for (c in 0 until cols) {
                if (size == count) break
                val x = ((width - w) * (c + 0.5) / cols).toInt().coerceIn(0, width - w)
                val y = ((height - h) * (r + 0.5) / rows).toInt().coerceIn(0, height - h)
                add(Region(x, y, w, h))
            }
        }
    }

    /**
     * Estimated bytes for the whole image: [encodedBytes] holds the payload size per region in
     * [regions], [overhead] the bytes that do not scale with area.
     */
    fun estimate(width: Int, height: Int, regions: List<Region>, encodedBytes: List<Long>, overhead: Long): Long {
        require(regions.size == encodedBytes.size && regions.isNotEmpty())
        val sampleArea = regions.sumOf { it.area }
        val payload = encodedBytes.sumOf { max(0, it - overhead) }
        return overhead + (payload.toDouble() / sampleArea * width.toLong() * height).roundToLong()
    }
}

/**
 * Finds the lowest quality whose metric score reaches a target in at most [maxAttempts]
 * evaluations (bisection on an integer range, metric assumed to grow with quality).
 */
object QualitySearch {
    data class Result(val quality: Int, val score: Double, val attempts: Int, val reached: Boolean)

    fun lowestQuality(
        target: Double,
        range: IntRange = 1..100,
        maxAttempts: Int = 5,
        score: (Int) -> Double,
    ): Result {
        require(maxAttempts >= 1 && !range.isEmpty())
        var lo = range.first
        var hi = range.last
        var best: Pair<Int, Double>? = null  // lowest quality seen that reaches the target
        var highest: Pair<Int, Double>? = null
        var attempts = 0
        while (lo <= hi && attempts < maxAttempts) {
            val q = (lo + hi + 1) / 2
            val s = score(q)
            attempts++
            if (highest == null || q > highest.first) highest = q to s
            if (s >= target) {
                best = q to s
                hi = q - 1
            } else {
                lo = q + 1
            }
        }
        best?.let { return Result(it.first, it.second, attempts, true) }
        // Not reached within the budget: the highest quality tried is the best effort.
        val h = highest!!
        return Result(h.first, h.second, attempts, false)
    }
}
