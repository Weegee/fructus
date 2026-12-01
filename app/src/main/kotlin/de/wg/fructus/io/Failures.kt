// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import de.wg.fructus.core.codec.ImageTooLargeException
import de.wg.fructus.core.codec.UnsupportedImageException
import java.io.FileNotFoundException

/** Why opening, exporting or saving an image failed, as far as the person can act on it. */
enum class FailureKind {
    /** More pixels than Fructus edits, or more than this phone has memory for. */
    TOO_LARGE,

    /** The phone ran out of memory. */
    MEMORY,

    /** The phone ran out of free space. */
    SPACE,

    /** The file is not one of the four formats. */
    UNSUPPORTED,

    /** The file is one of the four formats but broken or cut off. */
    CORRUPT,

    /** The source can no longer be read: permission or file gone. */
    UNREADABLE,

    /** Anything else: encoder, renderer, provider. */
    OTHER,
}

/** An open or export that failed; [kind] says why, for the message. */
class ImageFailure(val kind: FailureKind, cause: Throwable?) : java.io.IOException("image failed: $kind", cause)

/** Sorts exceptions into [FailureKind]; pure, so it runs as a JVM test. */
object Failures {
    fun kindOf(error: Throwable): FailureKind {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth++ < 8) {
            when {
                e is ImageFailure -> return e.kind
                e is ImageTooLargeException -> return FailureKind.TOO_LARGE
                e is OutOfMemoryError -> return FailureKind.MEMORY
                e is UnsupportedImageException -> return FailureKind.UNSUPPORTED
                e is SecurityException || e is FileNotFoundException -> return FailureKind.UNREADABLE
                isNoSpace(e) -> return FailureKind.SPACE
            }
            e = e.cause
        }
        return FailureKind.OTHER
    }

    /** `ENOSPC` reaches Java as an IOException or ErrnoException with this text. */
    fun isNoSpace(e: Throwable): Boolean {
        val text = e.message ?: return false
        return "ENOSPC" in text || "No space left" in text
    }
}
