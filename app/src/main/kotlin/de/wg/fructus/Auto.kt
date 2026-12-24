// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.render.AutoAdjust
import de.wg.fructus.core.render.AutoInput
import de.wg.fructus.core.render.MeasureImage
import de.wg.fructus.core.render.Primaries

/**
 * Auto by the method `shader/auto.json` ([json]) names. It owns every slider for light and colour: those the method
 * does not set go to 0, so the result depends on the photo and not on what the sliders held before.
 */
class Auto(json: String, slidersJson: String) {
    private val rules = AutoAdjust(json, slidersJson)

    /** The sliders the method computes. */
    val sliders: List<String> get() = rules.sliders

    /**
     * The absolute values of [OWNED] for the photo with the edit [state]. [prepare] and [measure] are those of
     * [AutoAdjust.compute]: the values they are asked for go on top of [state] with [OWNED] at 0.
     */
    fun compute(
        state: EditState,
        primaries: Primaries,
        exposureBiasEv: Double,
        gainMap: Boolean,
        prepare: (Map<String, Int>) -> Unit,
        measure: (Map<String, Int>) -> MeasureImage,
    ): Map<String, Int> {
        val others = state.withZeroed(OWNED)
        val input = AutoInput(Adjustment.entries.associate { it.key to others[it] }, primaries, exposureBiasEv, gainMap)
        return OWNED.associateWith { 0 } + rules.compute(input, prepare, measure).values
    }

    companion object {
        /** The sliders for light and colour (keys of [Adjustment]); all measure images start with these at 0. */
        val OWNED: Set<String> = listOf(
            Adjustment.EXPOSURE, Adjustment.BRILLIANCE, Adjustment.HIGHLIGHTS, Adjustment.SHADOWS, Adjustment.CONTRAST,
            Adjustment.BRIGHTNESS, Adjustment.BLACK_POINT, Adjustment.SATURATION, Adjustment.VIBRANCE, Adjustment.WARMTH,
            Adjustment.TINT,
        ).mapTo(LinkedHashSet()) { it.key }
    }
}
