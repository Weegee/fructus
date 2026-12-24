// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.floor

/**
 * The slider values a filter computes for each photo: the block `model` of its file under `shader/looks`, in the
 * form of a method block of `shader/auto.json` and run by the same rules ([AutoAdjust]) on the photo with no edits:
 * those of the method the block names, or of "rich". The values depend only on the photo. Scaled by the strength of
 * the filter ([scaled]), they take the place of what Auto set, and the person's own sliders come on top; the
 * filter's passes, if it has any, then run as for any other. `bench/filtermap.py` and `automap.filter_values` are
 * the twin; `bench/reference/KEY-check.json` binds the two.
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
            val method = block["method"] ?: "rich"
            val root = mapOf("method" to method, method to block, "a" to emptyMap<String, Any>())
            return FilterModel(AutoAdjust(root, slidersJson, null))
        }

        /** A computed value at a [strength] of 0 to 100, rounded as floor(x + 0.5) like every Auto value. */
        fun scaled(value: Int, strength: Int): Int = floor(value * strength / 100.0 + 0.5).toInt()
    }
}
