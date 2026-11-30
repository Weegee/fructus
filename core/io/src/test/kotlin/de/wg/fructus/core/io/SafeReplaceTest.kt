// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class SafeReplaceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val original = ByteArray(5000) { (it * 7).toByte() }
    private val export = ByteArray(3000) { (it * 13 + 1).toByte() }

    /** A source in memory; the switches make one step fail. */
    private inner class FakeTarget : ReplaceTarget {
        var bytes = original.copyOf()
        var refuseOpen = false
        var failAfter = -1 // fail a write after this many bytes, once
        var dropLastByte = false // provider silently keeps one byte less, once
        var refuseRollback = false
        var redactOnRead = false // like MediaStore without ACCESS_MEDIA_LOCATION
        var opens = 0

        override fun openTruncating(): OutputStream {
            if (refuseOpen) throw SecurityException("no write grant")
            opens++
            if (opens > 1 && refuseRollback) throw IOException("gone")
            bytes = ByteArray(0)
            val limit = failAfter.also { failAfter = -1 }
            val drop = dropLastByte.also { dropLastByte = false }
            return object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (limit >= 0 && size() + len > limit) {
                        super.write(b, off, limit - size())
                        bytes = toByteArray()
                        throw IOException("disk full")
                    }
                    super.write(b, off, len)
                }

                override fun close() {
                    val all = toByteArray()
                    bytes = if (drop) all.copyOf(all.size - 1) else all
                }
            }
        }

        override fun openRead(): InputStream =
            ByteArrayInputStream(if (redactOnRead) bytes.copyOf().also { if (it.size > 20) it.fill(0, 10, 20) } else bytes)
    }

    private fun files(): Pair<File, File> =
        tmp.newFile("export").apply { writeBytes(export) } to tmp.newFile("backup").apply { writeBytes(original) }

    @Test
    fun replacesAndChecks() {
        val (encoded, backup) = files()
        val t = FakeTarget()
        assertEquals(ReplaceResult.Replaced, SafeReplace { true }.replace(encoded, backup, t))
        assertArrayEquals(export, t.bytes)
    }

    @Test
    fun readBackWithHiddenMetadataStillCounts() {
        val (encoded, backup) = files()
        val t = FakeTarget().apply { redactOnRead = true }
        assertEquals(ReplaceResult.Replaced, SafeReplace { true }.replace(encoded, backup, t))
        assertArrayEquals(export, t.bytes)
    }

    @Test
    fun readBackThatDoesNotDecodeIsRolledBack() {
        val (encoded, backup) = files()
        val t = FakeTarget()
        var calls = 0
        // The first probe checks the export, the second the read-back, the third the rollback.
        val r = SafeReplace { calls++ != 1 }.replace(encoded, backup, t)
        assertTrue(r.toString(), r is ReplaceResult.RolledBack)
        assertArrayEquals(original, t.bytes)
    }

    @Test
    fun exportThatDoesNotDecodeIsNotWritten() {
        val (encoded, backup) = files()
        val t = FakeTarget()
        assertTrue(SafeReplace { false }.replace(encoded, backup, t) is ReplaceResult.NotWritten)
        assertTrue(SafeReplace { throw IllegalStateException("bad") }.replace(encoded, backup, t) is ReplaceResult.NotWritten)
        assertArrayEquals(original, t.bytes)
        assertEquals(0, t.opens)
    }

    @Test
    fun refusedWriteChangesNothing() {
        val (encoded, backup) = files()
        val t = FakeTarget().apply { refuseOpen = true }
        assertTrue(SafeReplace { true }.replace(encoded, backup, t) is ReplaceResult.NotWritten)
        assertArrayEquals(original, t.bytes)
    }

    @Test
    fun failedWriteIsRolledBack() {
        val (encoded, backup) = files()
        val t = FakeTarget().apply { failAfter = 1000 }
        val r = SafeReplace { true }.replace(encoded, backup, t)
        assertTrue(r.toString(), r is ReplaceResult.RolledBack)
        assertArrayEquals(original, t.bytes)
    }

    @Test
    fun shortWriteIsCaughtByTheReadBack() {
        val (encoded, backup) = files()
        val t = FakeTarget().apply { dropLastByte = true }
        assertTrue(SafeReplace { true }.replace(encoded, backup, t) is ReplaceResult.RolledBack)
        assertArrayEquals(original, t.bytes)
    }

    @Test
    fun failedRollbackIsReported() {
        val (encoded, backup) = files()
        val t = FakeTarget().apply { failAfter = 10; refuseRollback = true }
        val r = SafeReplace { true }.replace(encoded, backup, t)
        assertTrue(r is ReplaceResult.Damaged)
    }
}
