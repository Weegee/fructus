// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.render.AutoAdjust
import de.wg.fructus.core.render.AutoInput
import de.wg.fructus.core.render.MeasureImage
import de.wg.fructus.core.render.Primaries
import de.wg.fructus.ui.AutoStyle

/**
 * Auto in every [AutoStyle], each from its own block of `shader/auto.json` ([json]). Auto owns the sliders of all
 * styles: whatever the style, each of them is measured from 0 and set, so a change of style leaves no slider of the
 * other one behind.
 */
class StyledAuto(json: String, slidersJson: String) {
    private val rules = AutoStyle.entries.associateWith { AutoAdjust(json, slidersJson, it.method) }

    /** Every slider some style sets; all measure images start with these at 0. */
    val owned: Set<String> = rules.values.flatMapTo(LinkedHashSet()) { it.sliders }

    /**
     * The absolute values of [owned] for the photo with the edit [state] in [style]. [prepare] and [measure] are
     * those of [AutoAdjust.compute]: the values they are asked for go on top of [state] with [owned] at 0.
     */
    fun compute(
        style: AutoStyle,
        state: EditState,
        primaries: Primaries,
        exposureBiasEv: Double,
        gainMap: Boolean,
        prepare: (Map<String, Int>) -> Unit,
        measure: (Map<String, Int>) -> MeasureImage,
    ): Map<String, Int> {
        val own = rules.getValue(style)
        val others = state.withZeroed(owned - own.sliders.toSet())
        val input = AutoInput(Adjustment.entries.associate { it.key to others[it] }, primaries, exposureBiasEv, gainMap)
        return owned.associateWith { 0 } + own.compute(input, prepare, measure).values
    }
}
