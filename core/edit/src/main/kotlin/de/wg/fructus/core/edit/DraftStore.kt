// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The private session folder: a byte copy of the source and the draft next to it. Only the last
 * session is kept. The copy makes the app independent of the source app's read permission, which
 * ends with the process (PLAN 5.5, 10.4-5), so a draft is always restored from here.
 */
class DraftStore(private val dir: File) {
    val sourceFile: File get() = File(dir, "source")
    private val draftFile: File get() = File(dir, "draft.json")

    /**
     * Copies [input] next to the session and hands the copy to [verify] (for example a test
     * decode); only when both succeed does the copy replace the session, so a broken or
     * unsupported file leaves the old draft intact. Returns what [verify] returned.
     */
    @Throws(IOException::class)
    fun <T> importSource(input: InputStream, draft: Draft, verify: (File) -> T): T = synchronized(LOCK) {
        dir.mkdirs()
        val tmp = File(dir, "source.part")
        try {
            tmp.outputStream().use { input.copyTo(it) }
            val result = verify(tmp)
            // Drop the old draft first: a kill before write() leaves no draft, never a mismatched pair.
            draftFile.delete()
            if (!tmp.renameTo(sourceFile)) throw IOException("cannot move $tmp to $sourceFile")
            write(draft)
            result
        } finally {
            tmp.delete()
        }
    }

    /**
     * Swaps the stored source for a fresh read of the same photo (Android showed the location only after the
     * permission came), keeping the draft. The new bytes go in only when [verify] accepts them; returns whether they did.
     */
    @Throws(IOException::class)
    fun refreshSource(input: InputStream, verify: (File) -> Boolean): Boolean = synchronized(LOCK) {
        dir.mkdirs()
        val tmp = File(dir, "source.refresh")
        try {
            tmp.outputStream().use { input.copyTo(it) }
            if (!verify(tmp)) return false
            if (!tmp.renameTo(sourceFile)) throw IOException("cannot move $tmp to $sourceFile")
            true
        } finally {
            tmp.delete()
        }
    }

    /** Replaces the session with a copy of [input] without checking it. */
    @Throws(IOException::class)
    fun importSource(input: InputStream, draft: Draft): Unit = importSource(input, draft) { }

    /**
     * Writes [draft] atomically, so a kill mid-write leaves the previous draft intact. Returns
     * false and writes nothing when the stored draft belongs to another session: an image opened
     * in a second window replaced this one.
     */
    @Throws(IOException::class)
    fun save(draft: Draft): Boolean = synchronized(LOCK) {
        val stored = load()
        if (stored != null && stored.session != draft.session) return false
        write(draft)
        true
    }

    /** The session of the stored draft, or null when there is none. */
    fun storedSession(): String? = load()?.session

    private fun write(draft: Draft) {
        dir.mkdirs()
        val tmp = File(dir, "draft.json.part")
        tmp.writeText(draft.toJson())
        if (!tmp.renameTo(draftFile)) throw IOException("cannot move $tmp to $draftFile")
    }

    /** The saved draft, or null if there is none, its source copy is missing or it is unreadable. */
    fun load(): Draft? {
        if (!sourceFile.isFile || !draftFile.isFile) return null
        return try {
            Draft.fromJson(draftFile.readText())
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Deletes the session when its draft was last saved more than [maxAgeMillis] before [now]
     * (T-PRIV-1: private copies expire). A session whose draft cannot be read is deleted as well.
     * Returns the draft that was deleted, or null when nothing was deleted.
     */
    fun expire(now: Long, maxAgeMillis: Long = MAX_AGE_MILLIS): Draft? = synchronized(LOCK) {
        // A kill during an import leaves its part file behind; no session owns it.
        dir.listFiles { file -> file.name.endsWith(".part") }?.forEach { it.delete() }
        if (!sourceFile.isFile && !draftFile.isFile) return null
        val draft = load()
        if (draft != null && now - draft.savedAt <= maxAgeMillis) return null
        clear()
        draft
    }

    /** Removes the source copy and the draft. */
    fun clear() {
        synchronized(LOCK) { dir.listFiles()?.forEach { it.delete() } }
    }

    companion object {
        /** A draft nobody touched for seven days is deleted at the next start. */
        const val MAX_AGE_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

        /** All windows of the app share one process and one session folder. */
        private val LOCK = Any()
    }
}
