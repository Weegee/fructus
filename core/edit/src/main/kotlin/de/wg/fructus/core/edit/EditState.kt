// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/**
 * Everything the user has set for one image (PLAN 6.9). Immutable: every change makes a new
 * object, so undo is a stack of states. Values outside a tool's range are clamped.
 */
class EditState private constructor(private val values: IntArray, val auto: Boolean) {
    constructor() : this(IntArray(Adjustment.entries.size), false)

    operator fun get(tool: Adjustment): Int = values[tool.ordinal]

    fun with(tool: Adjustment, value: Int): EditState {
        val clamped = value.coerceIn(tool.range)
        if (clamped == values[tool.ordinal]) return this
        return EditState(values.copyOf().also { it[tool.ordinal] = clamped }, auto)
    }

    fun withAuto(on: Boolean): EditState = if (on == auto) this else EditState(values, on)

    /** True when nothing differs from the unedited image. */
    val isDefault: Boolean get() = !auto && values.all { it == 0 }

    override fun equals(other: Any?): Boolean =
        other is EditState && other.auto == auto && other.values.contentEquals(values)

    override fun hashCode(): Int = values.contentHashCode() * 31 + auto.hashCode()

    override fun toString(): String =
        Adjustment.entries.filter { this[it] != 0 }
            .joinToString(", ", "EditState(auto=$auto, ", ")") { "${it.key}=${this[it]}" }

    companion object {
        val DEFAULT = EditState()
    }
}
