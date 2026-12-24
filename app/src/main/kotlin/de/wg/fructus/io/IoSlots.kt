// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * The places blocking work of the editor runs on. Each is one slot: its work runs one task at a time, in order,
 * and a slot never waits for the other. The draft writes must keep their order (the last edit wins), and an
 * export, which encodes for seconds, must not delay opening a photo or saving the draft.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IoSlots {
    /** The draft, the session copy, opening a photo, the checks of the export sheet. */
    val session: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    /** Exports and the files they leave in the cache; exports run one after the other, as each needs the memory of a full-size photo. */
    val export: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
}
