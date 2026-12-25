// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi

/** How one export ended: the file, or why there is none. */
class ExportOutcome(val file: ExportedFile?, val failure: FailureKind? = null)

/**
 * The exports of one edit of one photo, by what was picked in "Format and size": going back to a choice takes its
 * file instead of rendering and encoding the photo again. Each export has its own file name, so a finished file is
 * never written to again. Call it on one thread, the main one.
 *
 * [start] begins an export under a name; [discard] deletes the files of a name, also of an export that was
 * cancelled and still writes.
 */
class ExportCache(
    private val start: (ExportOptions, String) -> Deferred<ExportOutcome>,
    private val discard: (String) -> Unit,
) {
    private class Entry(val name: String, val job: Deferred<ExportOutcome>)

    /** The least recently asked for comes first. */
    private val entries = LinkedHashMap<ExportOptions, Entry>()
    private var edit: Any? = null
    private var count = 0

    /** Whether an export is still running. */
    val running: Boolean get() = entries.values.any { it.job.isActive }

    /**
     * The export of [edit] with [options]: the one there is, or a new one. Another edit drops everything first. An
     * export that failed or was cancelled is not kept: asking again tries once more.
     */
    fun get(edit: Any, options: ExportOptions): Deferred<ExportOutcome> {
        if (edit != this.edit) clear()
        this.edit = edit
        entries.remove(options)?.let { known ->
            if (usable(known.job)) {
                entries[options] = known
                return known.job
            }
            drop(known)
        }
        val name = PREFIX + ++count
        return start(options, name).also { entries[options] = Entry(name, it) }
    }

    /**
     * Lets go of what [wanted] does not name: of the exports still running all, of the finished ones the oldest
     * beyond [finished] files in total.
     */
    fun trim(wanted: Set<ExportOptions>, finished: Int = MAX_FILES) {
        val others = entries.keys.filter { it !in wanted }
        val done = others.filter { entries.getValue(it).job.isCompleted }
        val spare = maxOf(0, finished - (entries.size - others.size))
        for (options in (others - done.toSet()) + done.dropLast(spare)) entries.remove(options)?.let(::drop)
    }

    /** Lets go of every export and its file. */
    fun clear() {
        entries.values.forEach(::drop)
        entries.clear()
        edit = null
    }

    private fun drop(entry: Entry) {
        entry.job.cancel()
        discard(entry.name)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun usable(job: Deferred<ExportOutcome>): Boolean =
        !job.isCancelled && (!job.isCompleted || job.getCompleted().file != null)

    companion object {
        /** Finished files kept for one edit: Optimal, "Smaller", one other slider value and one with another switch. */
        const val MAX_FILES = 4

        private const val PREFIX = "export-"
    }
}
