// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TextureScopeTest {
    @Test
    fun aRenderThatSucceedsFreesNothingExtra() {
        val scope = TextureScope()
        val freed = ArrayList<Int>()
        val result = scope.guard(free = { freed += it }) {
            scope.opened(1)
            scope.closed(1)
            "done"
        }
        assertEquals("done", result)
        assertTrue(freed.isEmpty())
    }

    @Test
    fun aFailureFreesWhatWasMadeAndNotFreedYet() {
        val scope = TextureScope()
        val freed = ArrayList<Int>()
        val error = IllegalStateException("draw failed")
        try {
            scope.guard(free = { freed += it }) {
                scope.opened(1)
                scope.opened(2)
                scope.opened(3)
                scope.closed(2)
                throw error
            }
            fail("expected the error")
        } catch (e: IllegalStateException) {
            assertSame(error, e)
        }
        assertEquals(listOf(1, 3), freed)
        assertEquals(0, scope.size)
    }

    @Test
    fun aTextureHandedOnIsNotFreed() {
        val scope = TextureScope()
        val freed = ArrayList<Int>()
        try {
            scope.guard(free = { freed += it }) {
                scope.opened(7)
                scope.closed(7) // pooled or taken by the cache
                error("boom")
            }
        } catch (_: IllegalStateException) {
        }
        assertTrue(freed.isEmpty())
    }

    @Test
    fun aFailureWhileFreeingDoesNotStopTheRest() {
        val scope = TextureScope()
        val freed = ArrayList<Int>()
        val error = RuntimeException("original")
        try {
            scope.guard(free = { if (it == 1) throw RuntimeException("gone") else freed += it }) {
                scope.opened(1)
                scope.opened(2)
                throw error
            }
        } catch (e: RuntimeException) {
            assertSame(error, e)
            assertEquals(1, e.suppressed.size)
        }
        assertEquals(listOf(2), freed)
    }

    @Test
    fun aTextureOpenedTwiceIsFreedOnce() {
        val scope = TextureScope()
        val freed = ArrayList<Int>()
        try {
            scope.guard(free = { freed += it }) {
                scope.opened(4)
                scope.opened(4)
                error("boom")
            }
        } catch (_: IllegalStateException) {
        }
        assertEquals(listOf(4), freed)
    }
}
