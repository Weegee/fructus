// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/**
 * How the display surface of the preview goes away without the main thread waiting for the render thread. The
 * release is posted to the render thread, which runs it after the frame in flight; until it has run, a frame that
 * fails on the vanishing surface is not an error of the surface path but the expected end of that surface, and
 * [leaving] says so. The render thread is a single thread, so a surface attached later is attached after the release.
 */
internal class SurfaceHandoff(private val renderThread: Executor) {
    private val pending = AtomicInteger(0)

    /** True from the moment a surface is told to go until the render thread has let go of it. */
    val leaving: Boolean get() = pending.get() > 0

    /** Posts [release] to the render thread and returns at once. */
    fun leave(release: () -> Unit) {
        pending.incrementAndGet()
        try {
            renderThread.execute {
                try {
                    release()
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (e: Throwable) {
            // Not accepted (the thread is shut down): nothing will run it.
            pending.decrementAndGet()
            throw e
        }
    }
}
