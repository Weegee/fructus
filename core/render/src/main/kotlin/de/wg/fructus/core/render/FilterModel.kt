// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.floor

/**
 * The slider values a filter computes for each photo: the block `model` of its file under `shader/looks`, in the
 * form of the block `rich` of `shader/auto.json` and run by the same rules ([AutoAdjust]) on the photo with no
 * edits. The values depend only on the photo. They come on top of the person's own sliders, scaled by the strength
 * of the filter ([scaled]); the filter's passes then run as for any other. `bench/filtermap.py` and
 * `automap.filter_values` are the twin; `bench/reference/athletic-check.json` binds the two.
 */
class FilterModel private constructor(private val rules: AutoAdjust) {
    /** The keys of `Adjustment.key` the filter sets. */
    val sliders: List<String> get() = rules.sliders

    /**
     * The value of each of [sliders] for a photo, at full strength, also before rounding. [measure] gives the measure image of the photo
     * for a set of slider values, with every other slider at 0 and without the filter ([GlesRenderer.measure]).
     */
    fun compute(primaries: Primaries, measure: (Map<String, Int>) -> MeasureImage): AutoResult =
        rules.compute(AutoInput(emptyMap(), primaries, exposureBiasEv = 0.0, gainMap = false), measure)

    companion object {
        /** The model in the text of a filter's file, or null when the file has no block `model`. */
        fun of(filterJson: String, slidersJson: String): FilterModel? {
            val block = (MiniJson.parse(filterJson) as Map<*, *>)["model"] as Map<*, *>? ?: return null
            val root = mapOf("method" to "rich", "rich" to block, "a" to emptyMap<String, Any>())
            return FilterModel(AutoAdjust(root, slidersJson, null))
        }

        /** A computed value at a [strength] of 0 to 100, rounded as floor(x + 0.5) like every Auto value. */
        fun scaled(value: Int, strength: Int): Int = floor(value * strength / 100.0 + 0.5).toInt()
    }
}
