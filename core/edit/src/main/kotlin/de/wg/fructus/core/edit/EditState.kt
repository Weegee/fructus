// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/**
 * Everything the user has set for one image (PLAN 6.9). Immutable: every change makes a new
 * object, so undo is a stack of states. Values outside a tool's range are clamped.
 *
 * A slider value has two parts, the one Auto set ([auto]) and what the person moved by hand on top of it ([hand]);
 * `state[tool]` is their sum. A filter that computes light and colour itself takes the place of Auto's part only.
 */
class EditState private constructor(
    private val hands: IntArray,
    private val autos: IntArray,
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
    constructor() : this(IntArray(Adjustment.entries.size), IntArray(Adjustment.entries.size), Crop(), null, FILTER_FULL)

    /** The value of [tool]: Auto's part and the person's together, held to the range. */
    operator fun get(tool: Adjustment): Int = (hands[tool.ordinal] + autos[tool.ordinal]).coerceIn(tool.range)

    /** The part of [tool] that Auto set. */
    fun auto(tool: Adjustment): Int = autos[tool.ordinal]

    /** The part of [tool] the person set on top of [auto]; may lie outside the range as long as the sum does not. */
    fun hand(tool: Adjustment): Int = hands[tool.ordinal]

    /** Sets the value of [tool]: Auto's part stays and the person's makes up the rest. A value of 0 clears both. */
    fun with(tool: Adjustment, value: Int): EditState {
        val clamped = value.coerceIn(tool.range)
        return when (clamped) {
            0 -> withParts(tool, 0, 0)
            this[tool] -> this
            else -> withParts(tool, clamped - auto(tool), auto(tool))
        }
    }

    /** Sets both parts of [tool]: Auto's is held to the range, the person's to what can still change the sum. */
    fun withParts(tool: Adjustment, hand: Int, auto: Int): EditState {
        val i = tool.ordinal
        val a = auto.coerceIn(tool.range)
        val h = hand.coerceIn(minOf(tool.range.first - a, tool.range.first), maxOf(tool.range.last - a, tool.range.last))
        if (h == hands[i] && a == autos[i]) return this
        return EditState(hands.copyOf().also { it[i] = h }, autos.copyOf().also { it[i] = a }, crop, filter, filterStrength)
    }

    fun withCrop(next: Crop): EditState = if (next == crop) this else EditState(hands, autos, next, filter, filterStrength)

    /**
     * Chooses the filter [key], or none with null (or an empty key). The first choice starts at full strength;
     * switching from one filter to another keeps the strength the person set; clearing forgets it.
     */
    fun withFilter(key: String?): EditState = withFilter(key, if (filter == null) FILTER_FULL else filterStrength)

    /** Sets the filter [key] with an explicit [strength] (clamped to 0..100); a null key clears the filter. */
    fun withFilter(key: String?, strength: Int): EditState {
        val k = key?.takeIf { it.isNotEmpty() }
        val s = if (k == null) FILTER_FULL else strength.coerceIn(0, FILTER_FULL)
        return if (k == filter && s == filterStrength) this else EditState(hands, autos, crop, k, s)
    }

    /**
     * Sets the strength of the chosen filter, clamped to 0..100; without a filter there is nothing to set. A
     * filter at strength 0 still counts as an edit ([isDefault] is false), but the renderer skips it.
     */
    fun withFilterStrength(strength: Int): EditState =
        if (filter == null) this else withFilter(filter, strength)

    /** True when nothing differs from the unedited image. */
    val isDefault: Boolean get() = Adjustment.entries.all { this[it] == 0 } && crop.isDefault && filter == null

    override fun equals(other: Any?): Boolean =
        other is EditState && other.crop == crop && other.filter == filter &&
            other.filterStrength == filterStrength && other.hands.contentEquals(hands) && other.autos.contentEquals(autos)

    override fun hashCode(): Int =
        (((hands.contentHashCode() * 31 + autos.contentHashCode()) * 31 + crop.hashCode()) * 31 + filter.hashCode()) * 31 +
            filterStrength

    override fun toString(): String {
        val head = Adjustment.entries.filter { hand(it) != 0 || auto(it) != 0 }
            .joinToString(", ", "EditState(", "") { "${it.key}=${hand(it)}" + if (auto(it) != 0) "+auto ${auto(it)}" else "" }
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
