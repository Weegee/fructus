// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.SharedPreferences

/** The tour to show: these step IDs in this order, beginning at [start]. [isNew]: only what an update brought. */
data class Tour(val ids: List<String>, val start: Int = 0, val isNew: Boolean = false)

/**
 * Which steps of the introduction tour a person still has to see. It keeps the IDs of the seen steps, not a
 * version number, so skipped versions and downgrades need no special case. An ID is never reused; a step whose
 * meaning changes gets a new one. [ids] is the order of the tour.
 */
class TourState(private val prefs: SharedPreferences, private val ids: List<String>) {

    /** The tour that starts by itself now, or null. Unreadable or unwritable state means no tour. */
    fun automatic(): Tour? {
        val (seen, firstDone) = try {
            (prefs.getStringSet(SEEN, emptySet()).orEmpty()) to prefs.getBoolean(FIRST_DONE, false)
        } catch (e: ClassCastException) {
            return null
        }
        val unseen = ids.filter { it !in seen }
        // A state that cannot be kept would bring the same tour at every start.
        if (unseen.isEmpty() || !prefs.edit().putBoolean(FIRST_DONE, firstDone).commit()) return null
        // An interrupted first tour goes on where it stopped.
        return if (firstDone) Tour(unseen.takeLast(MAX_NEW), isNew = true) else Tour(ids, ids.indexOf(unseen.first()))
    }

    /** The whole tour, on request. */
    fun replay(): Tour = Tour(ids)

    /** A step was left with Next or by using what it shows. */
    fun mark(id: String) = write(seen() + id, firstDone = null)

    /** The tour ended, by its last step or early: everything there is now counts as seen. */
    fun finish() = write(seen() + ids, firstDone = true)

    private fun seen(): Set<String> = try {
        prefs.getStringSet(SEEN, emptySet()).orEmpty()
    } catch (e: ClassCastException) {
        emptySet()
    }

    private fun write(seen: Set<String>, firstDone: Boolean?) {
        val edit = prefs.edit().putStringSet(SEEN, seen)
        if (firstDone != null) edit.putBoolean(FIRST_DONE, firstDone)
        edit.apply()
    }

    private companion object {
        const val SEEN = "seen"
        const val FIRST_DONE = "first_done"
        const val MAX_NEW = 3
    }
}
