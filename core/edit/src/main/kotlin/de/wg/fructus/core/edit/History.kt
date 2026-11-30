// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/**
 * Undo and redo as two stacks of [EditState] around the [present] one (PLAN 6.9). One slider
 * drag is one step: the caller commits once on release. Reset is a step as well.
 */
data class History(
    val present: EditState = EditState.DEFAULT,
    val past: List<EditState> = emptyList(),
    val future: List<EditState> = emptyList(),
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Makes [next] the present state and clears redo; committing the present state changes nothing. */
    fun commit(next: EditState): History =
        if (next == present) this else History(next, (past + present).takeLast(LIMIT), emptyList())

    fun undo(): History =
        if (!canUndo) this else History(past.last(), past.dropLast(1), listOf(present) + future)

    fun redo(): History =
        if (!canRedo) this else History(future.first(), past + present, future.drop(1))

    /** Back to the unedited image, undoable. */
    fun reset(): History = commit(EditState.DEFAULT)

    companion object {
        /** Steps kept for undo. */
        const val LIMIT = 100
    }
}
