// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.AspectRatio
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.CropHandle
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.History
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.edit.SliderMath
import de.wg.fructus.replacesAuto
import de.wg.fructus.shown
import de.wg.fructus.withShown

/** Areas of the bottom navigation bar. */
enum class Area { ADJUST, FILTER, CROP }

/**
 * What one tap on Auto did: [changed] the picture, and [set] that many sliders to a value other than 0. With
 * [blockedBy], the key of a filter that computes light and colour itself, it did nothing.
 */
data class AutoOutcome(val changed: Boolean, val set: Int, val blockedBy: String? = null)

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

    /** Selected tool of the Adjust row. */
    var selected: Adjustment by mutableStateOf(Adjustment.EXPOSURE)
        private set
    var area: Area by mutableStateOf(Area.ADJUST)
        private set

    /** True while Compare is held (or switched on by an accessibility service). */
    var comparing: Boolean by mutableStateOf(false)

    val hasChanges: Boolean get() = !live.isDefault

    /** The crop as it was when the running crop drag began; null between drags. */
    var cropBase: Crop? by mutableStateOf(null)
        private set

    /** True while a handle, the image or the straighten ruler is being dragged. */
    val cropDragging: Boolean get() = cropBase != null

    /** What Reset undoes: only the geometry in the crop area, only the filter in the filter area, everything elsewhere. */
    val canReset: Boolean
        get() = when (area) {
            Area.CROP -> !live.crop.isDefault
            Area.FILTER -> live.filter != null
            else -> hasChanges
        }

    fun replace(next: History) {
        cropBase = null
        history = next
        live = next.present
    }

    fun select(tool: Adjustment) {
        commitPending()
        selected = tool
    }

    fun selectArea(next: Area) {
        commitPending()
        area = next
    }

    /**
     * A drag moved the slider of [tool] to [value]; nothing is committed yet. Each tick starts from the parts the
     * slider had before the drag, so passing 0 on the way forgets nothing.
     */
    fun slide(tool: Adjustment, value: Int) {
        val before = history.present
        live = live.withParts(tool, before.hand(tool), before.auto(tool)).withShown(tool, value)
    }

    /** The drag ended: one step on the undo stack. */
    fun commitPending() = commit(live)

    fun step(tool: Adjustment, delta: Int) = commit(live.withShown(tool, SliderMath.step(tool, live.shown(tool), delta)))

    fun zero(tool: Adjustment) = commit(live.withShown(tool, 0))

    /**
     * Auto: sets every slider of [values] to its absolute value as one undo step. A running drag is committed first;
     * values equal to the current ones add no step. Sliders not in [values], the filter and the crop stay. While a
     * filter takes the place of Auto ([replacesAuto]) nothing would show, so nothing is changed.
     */
    fun applyAuto(values: Map<Adjustment, Int>): AutoOutcome {
        commitPending()
        if (live.replacesAuto) return AutoOutcome(changed = false, set = 0, blockedBy = live.filter)
        val before = history
        commit(values.entries.fold(live) { state, (tool, value) -> state.withParts(tool, hand = 0, auto = value) })
        return AutoOutcome(changed = history != before, set = values.values.count { it != 0 })
    }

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
        when (area) {
            Area.CROP -> commit(live.withCrop(Crop()))
            Area.FILTER -> resetFilter()
            else -> update(history.reset())
        }
    }

    /**
     * Chooses the filter [key], or none with null: one step. The first filter starts at full strength, switching
     * keeps the strength ([EditState.withFilter]); choosing the filter that is already on changes nothing.
     */
    fun selectFilter(key: String?) = commit(live.withFilter(key))

    /** A drag moved the filter strength to [value] (0 to 100); nothing is committed until [commitPending]. */
    fun slideFilterStrength(value: Int) {
        live = live.withFilterStrength(value)
    }

    /** The filter strength was set by a single action (accessibility, tap on the value): one step. */
    fun setFilterStrength(value: Int) = commit(live.withFilterStrength(value))

    /** Removes the filter and its strength: one step. */
    fun resetFilter() = commit(live.withFilter(null))

    /** Turns the picture a quarter to the left: one step. */
    fun rotateLeft() = commit(live.withCrop(live.crop.rotatedLeft()))

    /** Mirrors the picture left to right: one step. */
    fun mirror() = commit(live.withCrop(live.crop.mirrored()))

    /** A new frame shape; [landscape] null lets the frame follow the image's orientation. */
    fun setAspect(aspect: AspectRatio, landscape: Boolean?, upright: ImageSize) {
        commitPending()
        commit(live.withCrop(live.crop.withAspect(aspect, landscape, upright)))
    }

    /** A handle was dragged by [dx], [dy] upright pixels since the drag began; committed on release. */
    fun resizeCrop(handle: CropHandle, dx: Double, dy: Double, upright: ImageSize, minPx: Double) {
        val base = cropBase ?: live.crop.also { cropBase = it }
        live = live.withCrop(base.resized(handle, dx, dy, upright, minPx))
    }

    /** The image was dragged by [dx], [dy] upright pixels since the drag began; the crop goes the other way. */
    fun moveCrop(dx: Double, dy: Double, upright: ImageSize) {
        val base = cropBase ?: live.crop.also { cropBase = it }
        live = live.withCrop(base.moved(-dx, -dy, upright))
    }

    /** The ruler was dragged to [tenths]; committed on release. */
    fun slideAngle(tenths: Int, upright: ImageSize, minPx: Double = Crop.MIN_PX) {
        val base = cropBase ?: live.crop.also { cropBase = it }
        live = live.withCrop(base.withAngle(tenths, upright, minPx))
    }

    /** The angle was set by a single action (accessibility, tap on the value): one step. */
    fun setAngle(tenths: Int, upright: ImageSize) {
        commitPending()
        commit(live.withCrop(live.crop.withAngle(tenths, upright)))
    }

    private fun commit(next: EditState) {
        cropBase = null
        live = next
        update(history.commit(next))
    }

    private fun update(next: History) {
        val changed = next != history
        cropBase = null
        history = next
        live = next.present
        if (changed) onCommit(next)
    }
}
