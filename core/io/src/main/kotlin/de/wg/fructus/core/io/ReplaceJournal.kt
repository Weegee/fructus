// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import java.io.File

/**
 * A note on disk that "Replace original" is under way (T-PROC, PLAN 6.7). The process can die between
 * truncating the source and writing the last byte; the note and the [backup] of the source let the next
 * start put the original back. Order of use: write [backup] completely, [begin], replace, [end].
 */
class ReplaceJournal(private val dir: File) {
    /** The source as it was before the replace, complete when [begin] runs. */
    val backup: File get() = File(dir, "backup")
    private val marker: File get() = File(dir, "pending")

    /** The replace of [uri] starts now; call after [backup] is written. */
    fun begin(uri: String) {
        dir.mkdirs()
        val tmp = File(dir, "pending.part")
        tmp.writeText(uri)
        if (!tmp.renameTo(marker)) marker.writeText(uri)
    }

    /** The replace is over, however it ended. [backup] stays: the caller keeps or deletes it. */
    fun end() {
        marker.delete()
        File(dir, "pending.part").delete()
    }

    /** What an earlier run left behind: the source URI and its [backup], or null when nothing is pending. */
    fun pending(): Pending? {
        if (!marker.isFile || !backup.isFile) return null
        val uri = runCatching { marker.readText() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return Pending(uri, backup)
    }

    /** Removes the note and the backup. */
    fun clear() {
        end()
        backup.delete()
    }

    class Pending(val uri: String, val backup: File)
}
