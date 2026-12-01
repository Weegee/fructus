// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/**
 * Everything the user has set for one image (PLAN 6.9). Immutable: every change makes a new
 * object, so undo is a stack of states. Values outside a tool's range are clamped.
 */
class EditState private constructor(
    private val values: IntArray,
    val auto: Boolean,
    /** Turn, mirror, angle and crop (PLAN 2.5). */
    val crop: Crop,
    /**
     * The chosen filter (PLAN 6.2 step 10) as a plain key; null is none. The key is not checked here: a draft
     * from a newer build may carry a key this build does not know, and it must load, survive and render nothing.
     */
    val filter: String?,
    /** Strength of [filter], 0 to 100. Always [FILTER_FULL] while no filter is set, so equal edits are equal. */
    val filterStrength: Int,
) {
    constructor() : this(IntArray(Adjustment.entries.size), false, Crop(), null, FILTER_FULL)

    operator fun get(tool: Adjustment): Int = values[tool.ordinal]

    fun with(tool: Adjustment, value: Int): EditState {
        val clamped = value.coerceIn(tool.range)
        if (clamped == values[tool.ordinal]) return this
        return EditState(values.copyOf().also { it[tool.ordinal] = clamped }, auto, crop, filter, filterStrength)
    }

    fun withAuto(on: Boolean): EditState = if (on == auto) this else EditState(values, on, crop, filter, filterStrength)

    fun withCrop(next: Crop): EditState = if (next == crop) this else EditState(values, auto, next, filter, filterStrength)

    /**
     * Chooses the filter [key], or none with null (or an empty key). The first choice starts at full strength;
     * switching from one filter to another keeps the strength the person set; clearing forgets it.
     */
    fun withFilter(key: String?): EditState = withFilter(key, if (filter == null) FILTER_FULL else filterStrength)

    /** Sets the filter [key] with an explicit [strength] (clamped to 0..100); a null key clears the filter. */
    fun withFilter(key: String?, strength: Int): EditState {
        val k = key?.takeIf { it.isNotEmpty() }
        val s = if (k == null) FILTER_FULL else strength.coerceIn(0, FILTER_FULL)
        return if (k == filter && s == filterStrength) this else EditState(values, auto, crop, k, s)
    }

    /**
     * Sets the strength of the chosen filter, clamped to 0..100; without a filter there is nothing to set. A
     * filter at strength 0 still counts as an edit ([isDefault] is false), but the renderer skips it.
     */
    fun withFilterStrength(strength: Int): EditState =
        if (filter == null) this else withFilter(filter, strength)

    /** True when nothing differs from the unedited image. */
    val isDefault: Boolean get() = !auto && values.all { it == 0 } && crop.isDefault && filter == null

    override fun equals(other: Any?): Boolean =
        other is EditState && other.auto == auto && other.crop == crop && other.filter == filter &&
            other.filterStrength == filterStrength && other.values.contentEquals(values)

    override fun hashCode(): Int =
        (((values.contentHashCode() * 31 + auto.hashCode()) * 31 + crop.hashCode()) * 31 + filter.hashCode()) * 31 +
            filterStrength

    override fun toString(): String {
        val head = Adjustment.entries.filter { this[it] != 0 }
            .joinToString(", ", "EditState(auto=$auto, ", "") { "${it.key}=${this[it]}" }
        val cropText = if (crop.isDefault) "" else ", $crop"
        val filterText = if (filter == null) "" else ", filter=$filter@$filterStrength"
        return "$head$cropText$filterText)"
    }

    companion object {
        val DEFAULT = EditState()

        /** Full filter strength, the start value of a chosen filter. */
        const val FILTER_FULL = 100
    }
}
