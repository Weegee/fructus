// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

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
 */
class SafeReplace(private val probe: (File) -> Boolean) {
    fun replace(encoded: File, backup: File, target: ReplaceTarget): ReplaceResult {
        val ok = try {
            probe(encoded)
        } catch (e: Exception) {
            return ReplaceResult.NotWritten(e)
        }
        if (!ok) return ReplaceResult.NotWritten(IOException("the export does not decode"))
        val expected = try {
            sha256(encoded.inputStream())
        } catch (e: IOException) {
            return ReplaceResult.NotWritten(e)
        }
        val out = try {
            target.openTruncating()
        } catch (e: Exception) {
            // Providers refuse (no grant, file gone) before they open, so nothing was truncated.
            return ReplaceResult.NotWritten(e)
        }
        val failure = try {
            out.use { o -> encoded.inputStream().use { it.copyTo(o) } }
            if (sha256(target.openRead()).contentEquals(expected)) null
            else IOException("the source does not hold the bytes written")
        } catch (e: Exception) {
            e
        }
        return if (failure == null) ReplaceResult.Replaced else rollBack(backup, target, failure)
    }

    private fun rollBack(backup: File, target: ReplaceTarget, cause: Throwable): ReplaceResult = try {
        val expected = sha256(backup.inputStream())
        target.openTruncating().use { o -> backup.inputStream().use { it.copyTo(o) } }
        if (sha256(target.openRead()).contentEquals(expected)) ReplaceResult.RolledBack(cause)
        else ReplaceResult.Damaged(cause)
    } catch (e: Exception) {
        cause.addSuppressed(e)
        ReplaceResult.Damaged(cause)
    }

    private fun sha256(input: InputStream): ByteArray = input.use { stream ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        digest.digest()
    }
}
