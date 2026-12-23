// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.graphics.Bitmap
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.render.FilterKeys
import de.wg.fructus.core.render.RenderException
import de.wg.fructus.core.render.RenderParams
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FilterThumbnailsTest {
    /** Records every call; the tile it returns is a fresh bitmap per call. */
    private class FakeRenderer : PreviewRenderer {
        val calls = CopyOnWriteArrayList<Triple<Bitmap, RenderParams, Int>>()

        @Volatile
        var gate: CountDownLatch? = null

        @Volatile
        var gateAt = -1

        override fun renderPreview(source: Bitmap, params: RenderParams, longEdge: Int): Bitmap {
            calls += Triple(source, params, longEdge)
            if (calls.size == gateAt) gate?.await(5, TimeUnit.SECONDS)
            return Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        }
    }

    private val renderer = FakeRenderer()
    private val thread = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val source = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
    private val tiles = FilterKeys.ALL.size + 1

    private fun make(debounce: Long = 40) = FilterThumbnails(renderer, thread.asCoroutineDispatcher(), scope, debounce, 160)

    @After
    fun stop() {
        scope.cancel()
        thread.shutdownNow()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            Thread.sleep(5)
        }
    }

    /** The edit as rendered with a filter comes from the caller: it adds the sliders a filter computes. */
    @Test
    fun eachTileIsRenderedAsShownWithItsFilter() {
        val t = FilterThumbnails(renderer, thread.asCoroutineDispatcher(), scope, 40, 160) { state ->
            if (state.filter == "athletic") state.with(Adjustment.EXPOSURE, 20) else state
        }
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        assertEquals(listOf("athletic"), renderer.calls.filter { it.second.sliders.exposure == 20 }.map { it.second.filter.key })
    }

    @Test
    fun aTileThatFailedIsDrawnAgainOnceItCanBe() {
        var broken = true
        val t = FilterThumbnails(renderer, thread.asCoroutineDispatcher(), scope, 40, 160) { state ->
            if (broken && state.filter == "athletic") throw RenderException("no GPU") else state
        }
        t.request("a", source, EditState.DEFAULT)
        waitFor("the other tiles") { t.thumbnails.value.size == tiles - 1 && "dark" in t.thumbnails.value }
        Thread.sleep(100)
        broken = false
        t.retryFailed()
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        Thread.sleep(100)
        val calls = renderer.calls.size
        t.retryFailed()
        Thread.sleep(150)
        assertEquals("nothing failed, nothing is drawn again", calls, renderer.calls.size)
    }

    @Test
    fun rendersTheUnfilteredTileFirstThenEveryFilterInOrder() {
        val t = make()
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        assertEquals(listOf<String?>(null) + FilterKeys.ALL, t.thumbnails.value.keys.toList())
        assertEquals(listOf<String?>(null) + FilterKeys.ALL, renderer.calls.map { it.second.filter.key })
        assertTrue(renderer.calls.all { it.second.filter.strength == 100 && it.third == 160 })
        // the source is scaled once to the tile size
        assertEquals(160, renderer.calls.first().first.width)
        assertEquals(120, renderer.calls.first().first.height)
        assertTrue(renderer.calls.all { it.first === renderer.calls.first().first })
    }

    @Test
    fun theChosenFilterAndItsStrengthDoNotRenderAgain() {
        val t = make()
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        val first = t.thumbnails.value
        t.request("a", source, EditState.DEFAULT.withFilter("sunny"))
        t.request("a", source, EditState.DEFAULT.withFilter("sunny", 30))
        Thread.sleep(200)
        assertEquals(tiles, renderer.calls.size)
        assertSame(first, t.thumbnails.value)
    }

    @Test
    fun anAdjustmentChangeRendersAgainWithTheAdjustmentAndKeepsTheOldSetUntilDone() {
        val t = make()
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        val first = t.thumbnails.value
        renderer.gate = CountDownLatch(1)
        renderer.gateAt = tiles + 3
        t.request("a", source, EditState.DEFAULT.with(Adjustment.EXPOSURE, 25).withFilter("sunny"))
        waitFor("second run underway") { renderer.calls.size >= tiles + 3 }
        assertSame(first, t.thumbnails.value) // not half old, half new
        renderer.gate!!.countDown()
        waitFor("second set") { t.thumbnails.value !== first }
        assertEquals(tiles, t.thumbnails.value.size)
        assertEquals(2 * tiles, renderer.calls.size)
        assertEquals(25, renderer.calls.last().second.sliders.exposure)
        assertEquals("dark", renderer.calls.last().second.filter.key)
        assertNotSame(first[null], t.thumbnails.value[null])
    }

    @Test
    fun aSliderDragRendersOnceAfterItRests() {
        val t = make(debounce = 150)
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        for (v in 1..20) {
            t.request("a", source, EditState.DEFAULT.with(Adjustment.EXPOSURE, v))
            Thread.sleep(10)
        }
        waitFor("one more set") { renderer.calls.size >= 2 * tiles }
        Thread.sleep(300)
        assertEquals(2 * tiles, renderer.calls.size)
        assertEquals(20, renderer.calls.last().second.sliders.exposure)
    }

    @Test
    fun aNewRequestCancelsTheRunningSet() {
        val t = make()
        renderer.gate = CountDownLatch(1)
        renderer.gateAt = 3
        t.request("a", source, EditState.DEFAULT)
        waitFor("third tile") { renderer.calls.size == 3 }
        t.request("b", source, EditState.DEFAULT.with(Adjustment.CONTRAST, 10))
        Thread.sleep(150) // the cancel of "a" reaches its coroutine while the tile is still blocked
        renderer.gate!!.countDown()
        waitFor("set of b") { renderer.calls.size >= 3 + tiles && t.thumbnails.value.size == tiles }
        Thread.sleep(100)
        // the set of "a" stopped after the tile in progress; "b" rendered completely
        assertEquals(3 + tiles, renderer.calls.size)
        assertTrue(renderer.calls.drop(3).all { it.second.sliders.contrast == 10 })
    }

    @Test
    fun aNewImageClearsTheOldTilesAtOnce() {
        val t = make()
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        val first = t.thumbnails.value
        renderer.gate = CountDownLatch(1)
        renderer.gateAt = tiles + 2
        t.request("b", source, EditState.DEFAULT)
        waitFor("second image underway") { renderer.calls.size >= tiles + 2 }
        assertTrue(t.thumbnails.value.size <= 1)
        assertNotSame(first, t.thumbnails.value)
        renderer.gate!!.countDown()
        waitFor("set of b") { t.thumbnails.value.size == tiles }
    }

    @Test
    fun clearEmptiesTheTilesAndTheNextRequestRendersAgain() {
        val t = make()
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles") { t.thumbnails.value.size == tiles }
        t.clear()
        assertTrue(t.thumbnails.value.isEmpty())
        t.request("a", source, EditState.DEFAULT)
        waitFor("all tiles again") { t.thumbnails.value.size == tiles }
        assertEquals(2 * tiles, renderer.calls.size)
    }
}
