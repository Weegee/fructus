// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import de.wg.fructus.core.codec.ImageTooLargeException
import de.wg.fructus.core.codec.UnsupportedImageException
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class FailuresTest {
    @Test
    fun sortsTheCausesThePersonCanActOn() {
        assertEquals(FailureKind.TOO_LARGE, Failures.kindOf(ImageTooLargeException(20_000, 10_000)))
        assertEquals(FailureKind.MEMORY, Failures.kindOf(OutOfMemoryError("Failed to allocate")))
        assertEquals(FailureKind.SPACE, Failures.kindOf(IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(FailureKind.UNSUPPORTED, Failures.kindOf(UnsupportedImageException("not a JPEG")))
        assertEquals(FailureKind.UNREADABLE, Failures.kindOf(SecurityException("grant revoked")))
        assertEquals(FailureKind.UNREADABLE, Failures.kindOf(FileNotFoundException()))
        assertEquals(FailureKind.OTHER, Failures.kindOf(IOException("encoder failed")))
    }

    @Test
    fun looksThroughWrappedCauses() {
        val wrapped = IOException("export failed", RuntimeException("decode", ImageTooLargeException(1, 1)))
        assertEquals(FailureKind.TOO_LARGE, Failures.kindOf(wrapped))
        assertEquals(FailureKind.SPACE, Failures.kindOf(IllegalStateException("x", IOException("No space left on device"))))
    }

    @Test
    fun anImageFailureKeepsItsKind() {
        assertEquals(FailureKind.CORRUPT, Failures.kindOf(IOException("outer", ImageFailure(FailureKind.CORRUPT, null))))
    }

    @Test
    fun aCauseLoopDoesNotHang() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertEquals(FailureKind.OTHER, Failures.kindOf(a))
    }
}
