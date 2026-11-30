// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import kotlin.math.abs
import kotlin.math.roundToInt

/** How the slider turns touch positions and button taps into whole values (T-UI-4). */
object SliderMath {
    /** Within this many units of 0 a drag snaps to 0; the − and + buttons still reach them. */
    const val SNAP = 2

    /** Value for a drag at [fraction] (0 = left end, 1 = right end) of [tool]'s track. */
    fun fromFraction(tool: Adjustment, fraction: Float): Int {
        val raw = (tool.min + fraction.coerceIn(0f, 1f) * (tool.max - tool.min)).roundToInt()
        return if (abs(raw) <= SNAP) 0 else raw
    }

    /** Position of [value] on the track, 0 to 1. */
    fun toFraction(tool: Adjustment, value: Int): Float =
        (value.coerceIn(tool.range) - tool.min).toFloat() / (tool.max - tool.min)

    /** One tap on − ([delta] −1) or + ([delta] 1). */
    fun step(tool: Adjustment, value: Int, delta: Int): Int = (value + delta).coerceIn(tool.range)
}
