// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The source file as "Replace original" sees it; the app backs it with a ContentResolver. */
interface ReplaceTarget {
    /** Opens the source for writing and truncates it (mode `"wt"`; `"w"` does not truncate everywhere). */
    @Throws(IOException::class)
    fun openTruncating(): OutputStream

    /** Opens the source for reading, to check what was written. */
    @Throws(IOException::class)
    fun openRead(): InputStream
}

/** Outcome of [SafeReplace.replace]. */
sealed interface ReplaceResult {
    /** The source now holds the export, checked byte for byte. */
    data object Replaced : ReplaceResult

    /** Nothing was written; the source is unchanged. */
    data class NotWritten(val cause: Throwable?) : ReplaceResult

    /** Writing failed; the backup was written back and checked. */
    data class RolledBack(val cause: Throwable?) : ReplaceResult

    /** Writing failed and so did writing the backup back. The session copy is still intact. */
    data class Damaged(val cause: Throwable?) : ReplaceResult
}

/**
 * Safe replace (PLAN 6.7): the export is encoded into the cache first, decoded once as a check
 * ([probe]), then written over the source with `"wt"` and read back. If anything after the first
 * byte fails, [backup] (the source as it was) is written back.
 *
 * The read-back counts as correct when it has the written length and decodes. It is not
 * compared byte for byte: MediaStore zeroes GPS values on read for apps without
 * ACCESS_MEDIA_LOCATION, so a correct write can read back different bytes of the same length.
 */
class SafeReplace(private val probe: (File) -> Boolean) {
    fun replace(encoded: File, backup: File, target: ReplaceTarget): ReplaceResult {
        val ok = try {
            probe(encoded)
        } catch (e: Exception) {
            return ReplaceResult.NotWritten(e)
        }
        if (!ok) return ReplaceResult.NotWritten(IOException("the export does not decode"))
        val out = try {
            target.openTruncating()
        } catch (e: Exception) {
            // Providers refuse (no grant, file gone) before they open, so nothing was truncated.
            return ReplaceResult.NotWritten(e)
        }
        val failure = try {
            out.use { o -> encoded.inputStream().use { it.copyTo(o) } }
            if (holds(target, encoded)) null else IOException("the source does not hold the bytes written")
        } catch (e: Exception) {
            e
        }
        return if (failure == null) ReplaceResult.Replaced else rollBack(backup, target, failure)
    }

    private fun rollBack(backup: File, target: ReplaceTarget, cause: Throwable): ReplaceResult = try {
        target.openTruncating().use { o -> backup.inputStream().use { it.copyTo(o) } }
        if (holds(target, backup)) ReplaceResult.RolledBack(cause) else ReplaceResult.Damaged(cause)
    } catch (e: Exception) {
        cause.addSuppressed(e)
        ReplaceResult.Damaged(cause)
    }

    /** Whether the source reads back with the length of [written] and decodes. */
    private fun holds(target: ReplaceTarget, written: File): Boolean {
        val back = File.createTempFile("readback", null, written.absoluteFile.parentFile)
        try {
            target.openRead().use { input -> back.outputStream().use { input.copyTo(it) } }
            return back.length() == written.length() && probe(back)
        } finally {
            back.delete()
        }
    }
}
