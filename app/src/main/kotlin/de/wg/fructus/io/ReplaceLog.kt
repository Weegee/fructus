// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import de.wg.fructus.core.io.ReplaceResult

/** How a replace ended, as the debug log names it. */
internal val ReplaceResult.logName: String
    get() = when (this) {
        ReplaceResult.Replaced -> "replaced"
        is ReplaceResult.NotWritten -> "not_written"
        is ReplaceResult.RolledBack -> "rolled_back"
        is ReplaceResult.Damaged -> "not_restored"
    }

/** What made a replace fail, for the stack trace in the debug log. */
internal val ReplaceResult.failureCause: Throwable?
    get() = when (this) {
        ReplaceResult.Replaced -> null
        is ReplaceResult.NotWritten -> cause
        is ReplaceResult.RolledBack -> cause
        is ReplaceResult.Damaged -> cause
    }
