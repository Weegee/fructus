// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.graphics.Bitmap
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.FilterKeys
import de.wg.fructus.core.render.PixelSize
import de.wg.fructus.core.render.RenderException
import de.wg.fructus.core.render.RenderParams
import de.wg.fructus.core.render.previewSize
import de.wg.fructus.toRenderParams
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What [FilterThumbnails] needs from the renderer: [de.wg.fructus.core.render.GlesRenderer.renderPreview]. */
fun interface PreviewRenderer {
    fun renderPreview(source: Bitmap, params: RenderParams, longEdge: Int): Bitmap
}

/**
 * The tiles of the filter strip: the image once without a filter (key null) and once with each filter of
 * [FilterKeys.ALL] at full strength, in that order, small and with the current adjustments and crop applied.
 * [shown] gives the edit as it is rendered with a filter: with the sliders that filter computes for the photo.
 *
 * Renders go through [dispatcher], which must be the thread that owns the renderer (it is not thread safe);
 * each tile is its own job there, so the main preview can interleave. A new [request] cancels the running one (after the tile in progress; a cancelled tile is dropped).
 * The tiles are cached for the source and the render parameters without the filter: choosing a filter or
 * dragging its strength renders nothing, an adjustment or crop change renders again after [debounceMs] of quiet,
 * and the old tiles stay on show until the new set is complete. A tile whose render fails is left out.
 */
class FilterThumbnails(
    private val renderer: PreviewRenderer,
    private val dispatcher: CoroutineDispatcher,
    scope: CoroutineScope,
    private val debounceMs: Long = DEBOUNCE_MS,
    private val longEdge: Int = LONG_EDGE,
    private val shown: suspend (EditState) -> EditState = { it },
) {
    private data class Request(val epoch: Int, val sourceId: Any, val source: Bitmap, val base: EditState)

    /** What a finished (or, for a new source, running) set of tiles was rendered from. */
    private data class Key(val sourceId: Any, val params: RenderParams)

    private val requests = MutableStateFlow<Request?>(null)
    private val _thumbnails = MutableStateFlow<Map<String?, Bitmap>>(emptyMap())

    /** The tiles in strip order (null is the unfiltered one); empty until the first set is rendering. */
    val thumbnails: StateFlow<Map<String?, Bitmap>> = _thumbnails

    /** Counts [clear] calls, so a request after a clear is never taken for the one before it. */
    private var epoch = 0
    private var rendered: Key? = null

    /** Whether a tile of the last set could not be drawn. */
    private var failed = false
    private var scaled: Pair<Bitmap, Bitmap>? = null

    init {
        scope.launch {
            requests.filterNotNull().collectLatest { render(it) }
        }
    }

    /**
     * Asks for the tiles of [source], which [sourceId] names (a new image needs a new id), with the adjustments
     * and crop of [state]; its own filter is ignored. Cheap to call on every change of [state].
     */
    fun request(sourceId: Any, source: Bitmap, state: EditState) {
        requests.value = Request(epoch, sourceId, source, state.withFilter(null))
    }

    /** Forgets the tiles, for example when the image is closed. */
    fun clear() {
        epoch++
        requests.value = null
        rendered = null
        failed = false
        scaled = null
        _thumbnails.value = emptyMap()
    }

    /** Draws the tiles again if one of them failed; cheap to call otherwise. */
    fun retryFailed() {
        if (failed) requests.value = requests.value?.copy(epoch = ++epoch)
    }

    private suspend fun render(request: Request) {
        val size = previewSize(PixelSize(request.source.width, request.source.height), longEdge)
        val params = request.base.toRenderParams(ImageSize(size.width, size.height))
        val key = Key(request.sourceId, params)
        val previous = rendered
        if (key == previous && !failed) return
        // A change to the same image waits for the slider to rest; a new image starts at once.
        val sameImage = previous?.sourceId == request.sourceId
        if (sameImage) delay(debounceMs) else {
            rendered = null
            _thumbnails.value = emptyMap()
        }
        val small = smallSource(request.source, size)
        val out = LinkedHashMap<String?, Bitmap>()
        var missing = false
        for (filterKey in listOf<String?>(null) + FilterKeys.ALL) {
            val tile = try {
                val filtered = shown(request.base.withFilter(filterKey, EditState.FILTER_FULL))
                    .toRenderParams(ImageSize(size.width, size.height))
                withContext(dispatcher) { renderer.renderPreview(small, filtered, longEdge) }
            } catch (e: RenderException) {
                null
            }
            if (tile != null) out[filterKey] = tile else missing = true
            // A new image shows tiles as they arrive; a changed one swaps the whole set at the end.
            if (!sameImage) _thumbnails.value = LinkedHashMap(out)
        }
        _thumbnails.value = out
        rendered = key
        failed = missing
    }

    private fun smallSource(source: Bitmap, size: PixelSize): Bitmap {
        scaled?.let { (from, small) -> if (from === source) return small }
        val small = if (size.width == source.width && size.height == source.height) source
        else Bitmap.createScaledBitmap(source, size.width, size.height, true)
        scaled = source to small
        return small
    }

    companion object {
        /** Long edge of a tile in pixels. */
        const val LONG_EDGE = 160

        /** Quiet time after the last change of the adjustments before the tiles render again. */
        const val DEBOUNCE_MS = 300L
    }
}
