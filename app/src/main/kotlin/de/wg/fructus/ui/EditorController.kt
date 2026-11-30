// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.History
import de.wg.fructus.core.edit.SliderMath

/** Areas of the bottom navigation bar. */
enum class Area { ADJUST, FILTER, CROP }

/**
 * State and actions of the editor without Android dependencies, so Compose tests drive it
 * directly. [live] is what the screen shows; during a drag it runs ahead of [history] and is
 * committed once on release, which makes one drag one undo step.
 */
class EditorController(initial: History = History(), private val onCommit: (History) -> Unit = {}) {
    var history: History by mutableStateOf(initial)
        private set
    var live: EditState by mutableStateOf(initial.present)
        private set

    /** Selected tool of the Adjust row; null is Auto. */
    var selected: Adjustment? by mutableStateOf(Adjustment.EXPOSURE)
        private set
    var area: Area by mutableStateOf(Area.ADJUST)
        private set

    /** True while Compare is held (or switched on by an accessibility service). */
    var comparing: Boolean by mutableStateOf(false)

    val hasChanges: Boolean get() = !live.isDefault

    fun replace(next: History) {
        history = next
        live = next.present
    }

    fun select(tool: Adjustment?) {
        commitPending()
        selected = tool
    }

    fun selectArea(next: Area) {
        commitPending()
        area = next
    }

    /** A drag moved the slider of [tool] to [value]; nothing is committed yet. */
    fun slide(tool: Adjustment, value: Int) {
        live = live.with(tool, value)
    }

    /** The drag ended: one step on the undo stack. */
    fun commitPending() = commit(live)

    fun step(tool: Adjustment, delta: Int) = commit(live.with(tool, SliderMath.step(tool, live[tool], delta)))

    fun zero(tool: Adjustment) = commit(live.with(tool, 0))

    fun setAuto(on: Boolean) = commit(live.withAuto(on))

    fun undo() {
        commitPending()
        update(history.undo())
    }

    fun redo() {
        commitPending()
        update(history.redo())
    }

    fun reset() {
        commitPending()
        update(history.reset())
    }

    private fun commit(next: EditState) {
        live = next
        update(history.commit(next))
    }

    private fun update(next: History) {
        val changed = next != history
        history = next
        live = next.present
        if (changed) onCommit(next)
    }
}
