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

    /** Replaces the session with a copy of [input]; the old draft is gone afterwards. */
    @Throws(IOException::class)
    fun importSource(input: InputStream, draft: Draft): Unit = synchronized(LOCK) {
        clear()
        dir.mkdirs()
        val tmp = File(dir, "source.part")
        tmp.outputStream().use { input.copyTo(it) }
        if (!tmp.renameTo(sourceFile)) throw IOException("cannot move $tmp to $sourceFile")
        write(draft)
    }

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

    /** Removes the source copy and the draft. */
    fun clear() {
        synchronized(LOCK) { dir.listFiles()?.forEach { it.delete() } }
    }

    private companion object {
        /** All windows of the app share one process and one session folder. */
        val LOCK = Any()
    }
}
