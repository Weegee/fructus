// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import de.wg.fructus.core.edit.Draft
import de.wg.fructus.core.edit.DraftStore
import de.wg.fructus.core.edit.History
import de.wg.fructus.core.render.GlesRenderer
import de.wg.fructus.core.render.PREVIEW_LONG_EDGE
import de.wg.fructus.core.render.RenderException
import de.wg.fructus.ui.DraftCard
import de.wg.fructus.ui.EditorController
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which view the app shows. */
enum class Screen { START, EDITOR }

/**
 * Holds the session across rotation; the draft on disk carries it across process death
 * (T-ROT-1, T-PROC-1). The source is always read from the session copy, never from its URI.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val store = DraftStore(File(app.filesDir, "session"))
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val glThread = Executors.newSingleThreadExecutor { Thread(it, "FructusPreview") }
    private val gl = glThread.asCoroutineDispatcher()
    private var renderer: GlesRenderer? = null
    private var draft: Draft? = null

    val controller = EditorController(onCommit = ::persist)

    var screen by mutableStateOf(Screen.START)
        private set
    var draftCard by mutableStateOf<DraftCard?>(null)
        private set
    var original by mutableStateOf<ImageBitmap?>(null)
        private set
    var preview by mutableStateOf<ImageBitmap?>(null)
        private set

    /** A message for the snackbar, as a string resource; null when there is none. */
    var message by mutableStateOf<Int?>(null)

    private var originalBitmap: Bitmap? = null

    init {
        viewModelScope.launch {
            val found = withContext(io) { store.load() }
            draft = found
            if (found != null && saved.get<Boolean>(KEY_EDITOR) == true) openDraft() else refreshCard()
        }
        viewModelScope.launch {
            snapshotFlow { controller.live to originalBitmap }
                .distinctUntilChanged()
                .conflate()
                .collect { (state, source) -> if (source != null) preview = render(source, state.toRenderParams()) }
        }
    }

    /** Copies the image at [uri] into the session folder and opens it; the old draft is replaced. */
    fun open(uri: Uri) {
        // Drop the old session first, so nothing edited meanwhile lands in the new draft.
        draft = null
        controller.replace(History())
        show(Screen.EDITOR)
        original = null
        preview = null
        originalBitmap = null
        viewModelScope.launch {
            val app = getApplication<Application>()
            var imported = false
            val result = withContext(io) {
                try {
                    val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: ""
                    val d = Draft(name, app.contentResolver.getType(uri) ?: "", System.currentTimeMillis())
                    val input = app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                    imported = true // importSource replaces the old session from its first step on
                    input.use { store.importSource(it, d) }
                    d to decode(store.sourceFile, PREVIEW_LONG_EDGE)
                } catch (e: IOException) {
                    Log.w(TAG, "cannot open $uri", e)
                    if (e is FileNotFoundException) R.string.error_read
                    else if (app.filesDir.usableSpace < 64L shl 20) R.string.error_space else R.string.error_format
                } catch (e: SecurityException) {
                    Log.w(TAG, "no read permission for $uri", e)
                    R.string.error_read
                }
            }
            if (result is Pair<*, *>) {
                draft = result.first as Draft
                controller.replace(History())
                showSource(result.second as Bitmap)
            } else {
                // Failed before the copy began: the old draft is intact, offer it again.
                // Failed during or after the copy: remove what is left of the new session.
                draft = withContext(io) {
                    if (imported) store.clear()
                    store.load() ?: null.also { store.clear() }
                }
                fail(result as Int)
            }
        }
    }

    /** Opens the saved draft with its history. */
    fun openDraft() {
        val d = draft ?: return
        show(Screen.EDITOR)
        controller.replace(d.history)
        viewModelScope.launch {
            val bitmap = withContext(io) {
                try {
                    decode(store.sourceFile, PREVIEW_LONG_EDGE)
                } catch (e: IOException) {
                    Log.w(TAG, "cannot decode the session copy", e)
                    null
                }
            }
            if (bitmap == null) fail(R.string.error_format) else showSource(bitmap)
        }
    }

    /** Back to the start view; the draft stays. */
    fun close() {
        controller.commitPending()
        show(Screen.START)
        refreshCard()
    }

    /** Commits a drag cut short (rotation, app sent to the background). */
    fun commitPending() = controller.commitPending()

    private fun show(next: Screen) {
        screen = next
        saved[KEY_EDITOR] = next == Screen.EDITOR
    }

    private fun showSource(bitmap: Bitmap) {
        originalBitmap = bitmap
        original = bitmap.asImageBitmap()
    }

    private fun fail(@StringRes text: Int) {
        message = text
        show(Screen.START)
        refreshCard()
    }

    private fun persist(history: History) {
        val d = (draft ?: return).copy(savedAt = System.currentTimeMillis(), history = history)
        draft = d
        viewModelScope.launch(io) {
            try {
                store.save(d)
            } catch (e: IOException) {
                Log.w(TAG, "cannot save the draft", e)
            }
        }
    }

    private fun refreshCard() {
        val d = draft ?: run { draftCard = null; return }
        viewModelScope.launch {
            val thumb = withContext(io) {
                try {
                    decode(store.sourceFile, THUMB_EDGE).asImageBitmap()
                } catch (e: IOException) {
                    null
                }
            }
            val time = DateUtils.formatDateTime(getApplication(), d.savedAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
            draftCard = DraftCard(d.sourceName, time, thumb)
        }
    }

    private suspend fun render(source: Bitmap, params: de.wg.fructus.core.render.RenderParams): ImageBitmap =
        withContext(gl) {
            try {
                val r = renderer ?: GlesRenderer(getApplication<Application>().assets).also { renderer = it }
                r.renderPreview(source, params).asImageBitmap()
            } catch (e: RenderException) {
                Log.e(TAG, "preview render failed; showing the unedited image", e)
                source.asImageBitmap()
            }
        }

    override fun onCleared() {
        glThread.execute { renderer?.close() }
        glThread.shutdown()
    }

    private companion object {
        const val TAG = "Fructus"
        const val KEY_EDITOR = "editor_open"
        const val THUMB_EDGE = 192

        /**
         * Decodes [file] upright (EXIF applied by ImageDecoder) with the long edge at most [edge].
         * A broken file ends as [IOException], never as a crash, whatever the decoder throws.
         */
        fun decode(file: File, edge: Int): Bitmap = try {
            decodeUnchecked(file, edge)
        } catch (e: RuntimeException) {
            throw IOException("cannot decode $file", e)
        }

        private fun decodeUnchecked(file: File, edge: Int): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val f = edge.toFloat() / maxOf(w, h)
                if (f < 1f) decoder.setTargetSize(maxOf(1, (w * f).toInt()), maxOf(1, (h * f).toInt()))
            }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }
}
