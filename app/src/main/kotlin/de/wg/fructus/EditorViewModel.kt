// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.content.Intent
import android.Manifest
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.PerformanceHintManager
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import android.view.Surface
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import de.wg.fructus.core.codec.Codec
import de.wg.fructus.core.codec.exposureBiasEv
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.codec.ImageLimits
import de.wg.fructus.core.codec.ImageTooLargeException
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.Draft
import de.wg.fructus.core.edit.DraftStore
import de.wg.fructus.core.edit.History
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.edit.SourceKind
import de.wg.fructus.core.edit.SourceRef
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.core.io.Blocked
import de.wg.fructus.core.io.CacheCleaner
import de.wg.fructus.core.io.ReplaceJournal
import de.wg.fructus.core.io.ReplaceResult
import de.wg.fructus.core.io.SafeReplace
import de.wg.fructus.core.io.SourceAction
import de.wg.fructus.core.io.SourceKinds
import de.wg.fructus.core.io.TargetPolicy
import de.wg.fructus.core.io.TrimAction
import de.wg.fructus.core.io.TrimPlan
import de.wg.fructus.core.io.Via
import de.wg.fructus.core.render.BitmapTileSource
import de.wg.fructus.core.render.FilterKeys
import de.wg.fructus.core.render.FilterModel
import de.wg.fructus.core.render.GlesRenderer
import de.wg.fructus.core.render.PREVIEW_LONG_EDGE
import androidx.compose.ui.unit.IntSize
import de.wg.fructus.ui.Orientation
import de.wg.fructus.ui.PreviewPath
import de.wg.fructus.ui.PERF_TAG
import de.wg.fructus.ui.perfLine
import de.wg.fructus.ui.PreviewSurfaceHost
import de.wg.fructus.ui.SurfaceHandoff
import de.wg.fructus.ui.perfLogEnabled
import de.wg.fructus.core.render.Primaries
import de.wg.fructus.core.render.RenderException
import de.wg.fructus.core.render.RenderParams
import de.wg.fructus.io.ExportOptions
import de.wg.fructus.io.FailureKind
import de.wg.fructus.io.Failures
import de.wg.fructus.io.ImageFailure
import de.wg.fructus.io.failureCause
import de.wg.fructus.io.logName
import de.wg.fructus.io.ExportCache
import de.wg.fructus.io.ExportOutcome
import de.wg.fructus.io.IoSlots
import de.wg.fructus.io.MemoryInfo
import de.wg.fructus.io.ExportedFile
import de.wg.fructus.io.Exporter
import de.wg.fructus.io.Preferences
import de.wg.fructus.io.PickedFolders
import de.wg.fructus.io.Settings
import de.wg.fructus.io.SourceAccess
import de.wg.fructus.io.Targets
import de.wg.fructus.ui.Area
import de.wg.fructus.ui.AutoOutcome
import de.wg.fructus.ui.DraftCard
import de.wg.fructus.ui.EditorController
import de.wg.fructus.ui.FilterThumbnails
import de.wg.fructus.ui.PreviewRenderer
import de.wg.fructus.ui.ExportSheetState
import de.wg.fructus.ui.ReplaceState
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which view the app shows. */
enum class Screen { START, EDITOR }

/**
 * Holds the session across rotation; the draft on disk carries it across process death
 * (T-ROT-1, T-PROC-1). The source is always read from the session copy, never from its URI.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class EditorViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app), PreviewSurfaceHost {
    private val store = DraftStore(File(app.filesDir, "session"))
    private val slots = IoSlots()

    /** Draft, session copy and opening: one slot, so the draft writes keep their order. Exports have their own, [slots]. */
    private val io = slots.session
    private val exportIo = slots.export
    private val perfLog = perfLogEnabled(app)
    private val glThread = Executors.newSingleThreadExecutor { Thread(it, "FructusPreview") }
    private val gl = glThread.asCoroutineDispatcher()

    /** Lets the display surface go without the main thread waiting for the render thread. */
    private val handoff = SurfaceHandoff(glThread)
    private var renderer: GlesRenderer? = null
    private var draft: Draft? = null
    private val journal = ReplaceJournal(File(app.cacheDir, "replace"))

    /** The edit at the moment something was saved, replaced, shared or copied; closing the editor on it ends the session. */
    private var exportedState: EditState? = null

    /** Memory pressure released the photo and the preview; [restoreAfterTrim] brings them back. */
    private var trimmed = false

    val controller = EditorController(onCommit = ::persist)

    /** The tiles of the filter strip; they render on the preview thread, so the renderer is never shared. */
    private val thumbnails = FilterThumbnails(
        PreviewRenderer { source, params, longEdge -> renderThumbnail(source, params, longEdge) },
        gl, viewModelScope, shown = { shownState(it) },
    )

    /** Draws one tile of the filter strip. Tests, which have no GPU, put their own here. */
    internal var renderThumbnail: (Bitmap, RenderParams, Int) -> Bitmap = { source, params, longEdge ->
        glRenderer().renderPreview(source, params, longEdge)
    }

    /** Tiles by filter key, in strip order; they follow the current adjustments and crop. */
    val filterThumbnails: StateFlow<Map<String, Bitmap>> get() = thumbnails.thumbnails

    var screen by mutableStateOf(Screen.START)
        private set

    private val settings = Settings(app)

    /** The choices on the settings page, for every photo; kept across starts. */
    var preferences by mutableStateOf(settings.load())
        private set

    /** True while the settings page lies over the editor; kept across rotation and process death. */
    var settingsOpen by mutableStateOf(saved.get<Boolean>(KEY_SETTINGS) == true)
        private set
    /** False while the picked folder for copies is gone or its access revoked. */
    var folderAvailable by mutableStateOf(true)
        private set

    /** What the placeholders of [message] stand for. */
    var messageArgs: List<String> = emptyList()
        private set
    var draftCard by mutableStateOf<DraftCard?>(null)
        private set
    var original by mutableStateOf<ImageBitmap?>(null)
        private set
    var preview by mutableStateOf<ImageBitmap?>(null)
        private set

    /**
     * Which way the preview reaches the screen. Auto is the surface with the bitmap as fallback; the debug build
     * takes Surface or Bitmap from the intent extra [de.wg.fructus.ui.EXTRA_PREVIEW_PATH] to compare both on the phone.
     */
    var previewPath by mutableStateOf(PreviewPath.AUTO)

    /** Set when the surface path failed (the reason is in the log under [PERF_TAG]): the editor then shows bitmaps only. */
    private var surfaceFailed by mutableStateOf(false)

    /** Counts surfaces coming and going, so that the preview renders again for the new place. */
    private var surfaces by mutableIntStateOf(0)

    /** Counts the measurements that worked after one that failed: the preview draws again, to show what an export saves. */
    private var remeasured by mutableIntStateOf(0)

    override val wanted: Boolean get() = previewPath != PreviewPath.BITMAP && !surfaceFailed

    override var frameSize by mutableStateOf<IntSize?>(null)
        private set

    override fun attach(surface: Surface) {
        glThread.execute {
            try {
                val r = glRenderer()
                r.attachDisplay(surface)
                Log.i(PERF_TAG, "surface path on (${r.rendererName})")
                Debug.log.info("render", "surface.on")
            } catch (e: Throwable) {
                failSurface("attach: ${e.message}", reason = "attach", error = e)
            }
            viewModelScope.launch { surfaces++ }
        }
    }

    override fun detach() {
        // The release runs on the render thread after the frame in flight; the main thread does not wait for it. A frame
        // that fails on the vanishing surface meanwhile is not held against the surface path (see [render]).
        handoff.leave { renderer?.detachDisplay() }
        frameSize = null
        viewModelScope.launch { surfaces++ }
    }

    /** Render faults already in the debug log for this photo; they would otherwise repeat with every frame. */
    private val reported = ConcurrentHashMap.newKeySet<String>()

    private fun reportOnce(event: String, error: Throwable) {
        if (reported.add(event)) Debug.log.error("render", event, error = error)
    }

    /** [reason] goes to the debug log unredacted, so it is text from this code only, never an exception message. */
    private fun failSurface(detail: String, reason: String = detail, error: Throwable? = null) {
        Log.w(PERF_TAG, "surface path off, using bitmaps: $detail")
        Debug.log.warn("render", "surface.off", "reason" to reason, error = error)
        viewModelScope.launch { surfaceFailed = true }
    }

    /** What [preview] shows: turns, mirror and whether the crop is applied. It changes together with [preview]. */
    var previewOrientation by mutableStateOf<Orientation?>(null)
        private set

    /** A message for the snackbar, as a string resource; null when there is none. */
    var message by mutableStateOf<Int?>(null)

    /** The export sheet; null while it is closed. */
    var exportSheet by mutableStateOf<ExportSheetState?>(null)
        private set

    /** A system prompt (write or trash request) for the activity to launch; null when none waits. */
    var systemRequest by mutableStateOf<SystemRequest?>(null)
        private set

    /** A share sheet intent for the activity to start; null when none waits. */
    var shareRequest by mutableStateOf<Intent?>(null)
        private set

    /** True while the snackbar for "Original replaced." offers Undo. */
    var canUndoReplace by mutableStateOf(false)
        private set

    /** The URI the last save or replace wrote, for the result of an EDIT request. */
    var lastSaved by mutableStateOf<Uri?>(null)
        private set

    /** The export the sheet acts on; it belongs to [exports], as does the one for the size of the other quality. */
    private var exportJob: Deferred<ExportOutcome>? = null

    /** The exports of the presets that are not picked, while their sizes are wanted. */
    private var presets: List<ExportOptions> = emptyList()
    private val exports = ExportCache(::exportOf, ::deleteExport)

    /** The action that reads the file of an export at the moment; the file stays until it is through. */
    private var actionJob: Job? = null

    /** The source as it was before the last replace, and where it went; for Undo. */
    private var replaced: Pair<Uri, File>? = null

    /** How the open photo is exported: the start values of [preferences] and what "Format and size" changed. */
    private var options = preferences.exportOptions
    private val exporter = Exporter(app.cacheDir, "Fructus " + versionName(app)) { MemoryInfo.availableBytes(app) }

    private var originalBitmap by mutableStateOf<Bitmap?>(null)

    /** Counts calls to [open]; a draft loaded before the latest one is stale. */
    private var opens = 0

    init {
        viewModelScope.launch {
            val (found, notice) = withContext(io) { startup(first = startedFor.getAndSet(getApplication<Application>()) !== getApplication<Application>()) }
            notice?.let { message = it }
            // An image arrived (cold start from a share or edit intent) while the old draft was
            // loading: that load is stale, and its draft is gone or about to be replaced.
            if (opens > 0) return@launch
            draft = found
            if (found != null && saved.get<Boolean>(KEY_EDITOR) == true) {
                openDraft()
            } else {
                showSettings(false)
                refreshCard()
            }
        }
        viewModelScope.launch {
            // The crop area shows the whole upright image, so leaving or entering it renders again.
            // The way to the screen is part of the key: a new surface or another path draws the picture again.
            // While a slider is dragged (the edit runs ahead of the history) the renders are drafts; the release commits,
            // which changes the key once more, so the picture that stays is always an exact render.
            snapshotFlow {
                Triple(controller.live, originalBitmap, controller.area == Area.CROP) to
                    Way(surfaces, previewPath, dragging = controller.live != controller.history.present, remeasured)
            }
                .map { (key, way) ->
                    val (state, source, cropping) = key
                    // A filter that computes sliders has the photo measured here, once, before its first frame.
                    val seen = if (source == null) state else try {
                        shownState(state)
                    } catch (e: RenderException) {
                        Log.e(TAG, "cannot measure the photo for its filter; showing it without those sliders", e)
                        reportOnce("filter.measure_failed", e)
                        state
                    }
                    Triple(source?.let { it to seen.toRenderParams(ImageSize(it.width, it.height), angleAndCrop = !cropping) }, way, cropping)
                }
                .distinctUntilChanged()
                .runningFold(null as Wanted?) { last, (next, way, cropping) ->
                    Wanted(next, way, cropping, turnOnly = last != null && cropping && last.cropping && way == last.way && onlyTurned(last.next, next))
                }
                .filterNotNull()
                // In the crop area a turn or mirror spins the picture that is already there into place. Its render waits
                // until that has ended, so it does not share the GPU with the animation; several quick turns render once.
                .debounce { if (it.turnOnly) CROP_TURN_RENDER_DELAY_MS else 0L }
                .onEach { changedAt = System.nanoTime() }
                .conflate()
                .collect { wanted ->
                    val next = wanted.next
                    if (next != null) {
                        val shown = render(next.first, next.second, draft = wanted.way.dragging)
                        val g = next.second.geometry
                        when (shown) {
                            // On the surface the picture is already on screen; [preview] and its orientation stay
                            // as they were, for the crop area and for Compare.
                            is Shown.OnSurface -> frameSize = shown.size
                            is Shown.AsBitmap -> {
                                frameSize = null
                                previewOrientation = Orientation(g.quarterTurns, g.mirror, cropped = g.crop != null)
                                preview = shown.image
                            }
                        }
                        if (perfLog) {
                            Log.d(PERF_TAG, perfLine("update latency=%.1f ms", (System.nanoTime() - changedAt) / 1e6))
                        }
                    }
                }
        }
        viewModelScope.launch {
            // The tiles render only while the filter area is open; leaving it keeps them for the same image.
            snapshotFlow { Triple(controller.area == Area.FILTER, original, controller.live) }
                .collect { (open, image, state) ->
                    val source = originalBitmap
                    if (image == null || source == null) thumbnails.clear()
                    else if (open) requestThumbnails(source, state)
                }
        }
    }

    private fun requestThumbnails(source: Bitmap, state: EditState) = thumbnails.request(draft?.session ?: "", source, state)

    /**
     * Copies the image at [uri] into the session folder and opens it; the old draft is replaced.
     * [write] and [persistable] are the grants that came with it (PLAN 8.2).
     */
    fun open(uri: Uri, via: Via = Via.PICKER, write: Boolean = false, persistable: Boolean = false) {
        opens++
        reported.clear()
        val started = SystemClock.elapsedRealtime()
        Debug.log.info("open", "photo.open", "via" to via.name, "write" to write)
        // Drop the old session first, so nothing edited meanwhile lands in the new draft.
        var previous = draft?.source
        draft = null
        closeExport()
        forgetExport()
        filterValues.clear()
        replaced?.second?.delete()
        replaced = null
        canUndoReplace = false
        exportedState = null
        trimmed = false
        controller.replace(History())
        show(Screen.EDITOR)
        showSettings(false)
        original = null
        preview = null
        originalBitmap = null
        viewModelScope.launch {
            val app = getApplication<Application>()
            var noGrant = false
            val result = withContext(io) {
                try {
                    // On a cold start the draft may not be loaded yet; its grant still needs releasing.
                    if (previous == null) previous = store.load()?.source
                    val persisted = persistable && via == Via.DOCUMENT && SourceAccess.persist(app, uri, write)
                    val info = SourceAccess.describe(app, uri, persisted)
                    val d = Draft(info.displayName, info.mimeType, System.currentTimeMillis(), source = info.ref,
                        session = UUID.randomUUID().toString())
                    val input = app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("no input stream for the image")
                    // The test decode runs on the staged copy: an unsupported file keeps the old draft.
                    d to input.use { store.importSource(it, d) { file -> decodeChecked(file, PREVIEW_LONG_EDGE) } }
                } catch (e: Exception) {
                    Log.w(TAG, "cannot open the image", e)
                    Debug.log.error("open", "photo.open_failed", "failure" to Failures.kindOf(e).name, error = e)
                    // A gallery that hands over a MediaStore photo without a read grant (Google Photos, VIEW without
                    // FLAG_GRANT_READ_URI_PERMISSION): the app never allowed reading it, which is not "no longer".
                    noGrant = Failures.kindOf(e) == FailureKind.UNREADABLE && hasSecurityCause(e) &&
                        SourceKinds.of(uri.toString(), DocumentsContract.isDocumentUri(app, uri)) == SourceKind.MEDIA_STORE
                    if (noGrant) R.string.error_read_no_grant else openError(app, e)
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "out of memory while opening the image", e)
                    Debug.log.error("open", "photo.open_failed", "failure" to FailureKind.MEMORY.name, error = e)
                    R.string.error_memory
                }
            }
            if (result is Pair<*, *>) {
                if (previous?.uri != (result.first as Draft).source?.uri) SourceAccess.release(app, previous)
                draft = result.first as Draft
                controller.replace(History())
                val shown = result.second as Bitmap
                showSource(shown)
                Debug.log.info("open", "photo.opened", "dur_ms" to SystemClock.elapsedRealtime() - started,
                    "width" to shown.width, "height" to shown.height)
            } else {
                // The session is replaced only after a successful test decode, so the old draft
                // is intact: offer it again.
                draft = withContext(io) { store.load() ?: null.also { store.clear() } }
                val canAsk = noGrant && app.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED &&
                    photoAccessAskedFor != uri.toString()
                if (canAsk) {
                    // Ask once for this photo; the answer decides between reading it again and the honest message.
                    photoAccessAskedFor = uri.toString()
                    pendingOpen = PendingOpen(uri, via, write, persistable)
                    fail(null)
                    photoAccessRequest = true
                } else {
                    fail(result as Int)
                }
            }
        }
    }

    private class PendingOpen(val uri: Uri, val via: Via, val write: Boolean, val persistable: Boolean)

    private var pendingOpen: PendingOpen? = null

    /** The photo Android's question for photo access was asked for; it is never asked twice for the same one. */
    private var photoAccessAskedFor: String? = null

    /** Set while Android's question for access to photos is to be shown; the activity launches it and clears it. */
    var photoAccessRequest by mutableStateOf(false)
        private set

    fun photoAccessStarted() {
        photoAccessRequest = false
    }

    /**
     * Android's answer to the photo access question, after a gallery handed over a photo without a read grant. Allowed
     * (all photos, or the ones the person selected): the photo is opened again. Refused: the message says what to do.
     */
    fun onPhotoAccessResult(granted: Boolean) {
        val pending = pendingOpen ?: return
        pendingOpen = null
        if (granted) open(pending.uri, pending.via, pending.write, pending.persistable) else message = R.string.error_read_no_grant
    }

    /** Opens the saved draft with its history. */
    fun openDraft() {
        val d = draft ?: return
        show(Screen.EDITOR)
        controller.replace(d.history)
        viewModelScope.launch {
            val bitmap = withContext(io) {
                try {
                    decodeChecked(store.sourceFile, PREVIEW_LONG_EDGE)
                } catch (e: Exception) {
                    Log.w(TAG, "cannot decode the session copy", e)
                    Debug.log.error("open", "draft.open_failed", error = e)
                    e
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "out of memory while decoding the session copy", e)
                    Debug.log.error("open", "draft.open_failed", error = e)
                    e
                }
            }
            if (bitmap is Bitmap) showSource(bitmap) else fail(openError(getApplication(), bitmap as Throwable))
        }
    }

    /**
     * Back to the start view; the draft stays. Exception (T-PRIV-1): when the photo was saved, replaced, shared
     * or copied and nothing was edited since, the work is finished and the private copy goes.
     */
    fun close() {
        closeExport()
        controller.commitPending()
        val finished = exportedState != null && exportedState == controller.live
        show(Screen.START)
        if (finished) discardDraft() else refreshCard()
        glThread.execute { renderer?.releasePreviewCaches() }
    }

    /** Deletes the session: the source copy, the draft and the persistable grant of its source. */
    fun discardDraft() {
        val old = draft
        // Undo of a replace needs its copy for as long as the snackbar offers it; undoReplaceExpired removes it then.
        val keep = if (canUndoReplace) replaced?.second else null
        if (keep == null) replaced = null
        opens++
        draft = null
        draftCard = null
        forgetExport()
        filterValues.clear()
        exportedState = null
        controller.replace(History())
        originalBitmap = null
        original = null
        preview = null
        thumbnails.clear()
        viewModelScope.launch {
            withContext(io) { store.clear() }
            // The finished exports hold the edited photo at full size (T-PRIV-1). They go on the export slot, behind an
            // export still running, which would otherwise write its file after this cleanup.
            withContext(exportIo) {
                File(getApplication<Application>().cacheDir, CacheCleaner.EXPORT).listFiles()?.forEach { if (it != keep) it.delete() }
            }
            SourceAccess.release(getApplication(), old?.source)
        }
    }

    private fun markExported() {
        exportedState = controller.live
    }

    /** Housekeeping at the start, off the main thread: finish an interrupted replace, expire an old draft, empty the cache. */
    private fun startup(first: Boolean): Pair<Draft?, Int?> {
        val app = getApplication<Application>()
        var notice: Int? = null
        // A second window of the same process must not undo or delete what the first one is doing.
        if (!first) return store.load() to null
        journal.pending()?.let { pending ->
            val result = try {
                SafeReplace(Exporter::decodes).replace(pending.backup, pending.backup, SourceAccess.Target(app.contentResolver, Uri.parse(pending.uri)))
            } catch (e: Exception) {
                ReplaceResult.NotWritten(e)
            }
            Log.w(TAG, "an earlier replace was interrupted: $result")
            Debug.log.warn("save", "replace.interrupted",
                "result" to if (result == ReplaceResult.Replaced) "restored" else result.logName, error = result.failureCause)
            notice = if (result == ReplaceResult.Replaced) R.string.error_replace_interrupted_restored else R.string.error_replace_interrupted
        }
        journal.clear()
        CacheCleaner.clean(app.cacheDir)
        Targets.deleteStalePending(app)
        PickedFolders.deleteUnfinished(app)
        store.expire(System.currentTimeMillis())?.let { expired ->
            SourceAccess.release(app, expired.source)
            if (notice == null) notice = R.string.error_draft_expired
        }
        return store.load() to notice
    }

    /** Android asks for memory back (T-MEM-2): let go of what can be made again, keep the draft. */
    fun onTrimMemory(level: Int) {
        val actions = TrimPlan.actionsFor(level)
        if (actions.isEmpty()) return
        Debug.log.info("app", "app.trim", "level" to level)
        if (TrimAction.SAVE_DRAFT in actions) controller.commitPending()
        if (TrimAction.DROP_CACHES in actions) {
            thumbnails.clear()
            glThread.execute { renderer?.releasePreviewCaches() }
            presets = emptyList()
            exports.trim(setOf(options), finished = 1)
        }
        if (TrimAction.SHRINK_PREVIEW in actions && originalBitmap != null && !trimmed) shrinkPreview()
        if (TrimAction.RELEASE_GL in actions) {
            // The export in flight keeps its own renderer use; closing waits behind it on the same thread.
            glThread.execute { renderer?.close(); renderer = null }
        }
        if (TrimAction.RELEASE_IMAGES in actions && screen == Screen.EDITOR && !exports.running) {
            trimmed = true
            originalBitmap = null
            original = null
            preview = null
        }
    }

    /**
     * The app is shown again after [onTrimMemory]: draw the tiles of an open filter area again, as nothing else
     * changed that would ask for them, and decode a released photo from the session copy once more.
     */
    fun restoreAfterTrim() {
        // Without the photo the tiles follow when it is back.
        originalBitmap?.let { if (controller.area == Area.FILTER) requestThumbnails(it, controller.live) }
        if (!trimmed || screen != Screen.EDITOR || draft == null) return
        trimmed = false
        viewModelScope.launch {
            val bitmap = withContext(io) { runCatching { decode(store.sourceFile, PREVIEW_LONG_EDGE) }.getOrNull() }
            if (bitmap != null) showSource(bitmap) else fail(R.string.error_corrupt)
        }
    }

    /** Memory is short while editing: show the preview from half the size. */
    private fun shrinkPreview() {
        val current = originalBitmap ?: return
        val edge = maxOf(current.width, current.height) / 2
        if (edge < MIN_PREVIEW_EDGE) return
        viewModelScope.launch {
            val smaller = withContext(io) { runCatching { decode(store.sourceFile, edge) }.getOrNull() } ?: return@launch
            if (originalBitmap === current) showSource(smaller)
        }
    }

    /** Commits a drag cut short (rotation, app sent to the background). */
    fun commitPending() = controller.commitPending()

    private fun show(next: Screen) {
        screen = next
        saved[KEY_EDITOR] = next == Screen.EDITOR
        if (next == Screen.START) showSettings(false)
    }

    fun openSettings() = showSettings(true)

    fun closeSettings() = showSettings(false)

    private fun showSettings(open: Boolean) {
        settingsOpen = open
        saved[KEY_SETTINGS] = open
    }

    private fun showSource(bitmap: Bitmap) {
        originalBitmap = bitmap
        original = bitmap.asImageBitmap()
    }

    private fun fail(@StringRes text: Int?) {
        message = text
        show(Screen.START)
        refreshCard()
    }

    private fun persist(history: History) {
        val d = (draft ?: return).copy(savedAt = System.currentTimeMillis(), history = history)
        draft = d
        viewModelScope.launch(io) {
            try {
                if (!store.save(d)) withContext(Dispatchers.Main) { replacedElsewhere() }
            } catch (e: IOException) {
                Log.w(TAG, "cannot save the draft", e)
                Debug.log.error("save", "draft.save_failed", error = e)
            }
        }
    }

    /**
     * Checks that no other Fructus window opened an image meanwhile (the activity calls it in
     * onStart); if one did, this window's session is gone and it returns to the start view.
     */
    fun checkSession() {
        val mine = draft?.session ?: return
        viewModelScope.launch {
            val stored = withContext(io) { store.storedSession() }
            if (stored != mine && draft?.session == mine) replacedElsewhere()
        }
    }

    private fun replacedElsewhere() {
        if (draft == null) return
        draft = null
        closeExport()
        filterValues.clear()
        controller.replace(History())
        originalBitmap = null
        original = null
        preview = null
        message = R.string.error_replaced_elsewhere
        viewModelScope.launch {
            draft = withContext(io) { store.load() }
            show(Screen.START)
            refreshCard()
        }
    }

    /** The activity is new, for one after a change of language: the draft card holds a formatted date. */
    fun onRecreated() {
        if (screen == Screen.START) refreshCard()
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

    /** One step of the preview loop: what to render, which way it reaches the screen, and whether it only turns the crop view. */
    private class Wanted(val next: Pair<Bitmap, RenderParams>?, val way: Way, val cropping: Boolean, val turnOnly: Boolean)

    /**
     * How a render reaches the screen (a new surface or another path draws again), whether a drag is under way and how
     * often a filter's failed measurement was made up for.
     */
    private data class Way(val surfaces: Int, val path: PreviewPath, val dragging: Boolean, val remeasured: Int)

    /** True when [b] is [a] turned or mirrored and nothing else. */
    private fun onlyTurned(a: Pair<Bitmap, RenderParams>?, b: Pair<Bitmap, RenderParams>?): Boolean =
        a != null && b != null && a.first === b.first && a.second.copy(geometry = b.second.geometry) == b.second

    /** The renderer, made on first use; call it on the preview thread only. */
    private fun glRenderer(): GlesRenderer =
        renderer ?: GlesRenderer(getApplication<Application>().assets).also { renderer = it }

    /** When the edit last changed, for the latency in the log under [PERF_TAG]. */
    private var changedAt = 0L

    /** What the last tap on Auto did, for the message in the Adjust area; null again once shown ([autoOutcomeShown]). */
    var autoOutcome by mutableStateOf<AutoOutcome?>(null)
        private set

    /**
     * Tells the system how the GL thread fares with Auto, so that it clocks the cores up for a tap: made on that
     * thread at the first tap, null where the device has no such hints.
     */
    private var autoPace: PerformanceHintManager.Session? = null
    private var autoPaceAsked = false

    /** How long the last Auto tap worked; before the first one, longer than any goal. */
    private var lastAutoNs = 10 * AUTO_GOAL_NS

    /** True while Auto measures; further taps are dropped meanwhile. */
    private var autoRunning = false

    /** Auto's sliders and constants (`shader/auto.json`), read on first use on the preview thread. */
    private val autoRules by lazy {
        val assets = getApplication<Application>().assets
        fun read(name: String) = assets.open("shader/$name").bufferedReader().use { it.readText() }
        Auto(read("auto.json"), read("sliders.json"))
    }

    /** Measures one Auto: the slider values for a photo and an edit. Tests, which have no GPU, put their own here. */
    internal var computeAuto: suspend (Bitmap, EditState) -> Map<String, Int> = ::measureAuto

    /**
     * Auto: measures the photo as it is now, with the sliders Auto sets at 0 and every other one as set, and sets
     * those sliders to absolute values as one undo step. Does nothing without a source or while a tap still
     * measures, and only says why while a filter does the same work ([replacesAuto]).
     */
    fun auto() {
        val source = originalBitmap ?: return
        if (autoRunning) return
        autoRunning = true
        controller.commitPending()
        val started = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            try {
                val values = if (controller.live.replacesAuto) emptyMap() else computeAuto(source, controller.live)
                // Another photo was opened meanwhile: these values belong to the old one.
                if (originalBitmap !== source) return@launch
                autoOutcome = controller.applyAuto(values.entries.mapNotNull { (key, v) -> Adjustment.ofKey(key)?.let { it to v } }.toMap())
                Debug.log.info("render", "auto.applied", "dur_ms" to SystemClock.elapsedRealtime() - started)
            } catch (e: RenderException) {
                Log.e(TAG, "auto measure failed; the edit stays as it was", e)
                Debug.log.error("render", "auto.failed", error = e)
            } finally {
                autoRunning = false
            }
        }
    }

    /** The models of the filter files, by key, read on first use; null for a filter without one. */
    private val filterModels = HashMap<String, FilterModel?>()

    private fun filterModel(key: String): FilterModel? {
        if (key !in filterModels) {
            val assets = getApplication<Application>().assets
            fun read(name: String) = assets.open("shader/$name").bufferedReader().use { it.readText() }
            filterModels[key] = if (key in FilterKeys.ALL) FilterModel.of(read("looks/$key.json"), read("sliders.json")) else null
        }
        return filterModels[key]
    }

    /**
     * The sliders each filter computes for the open photo, measured once when first needed and kept until another
     * photo takes its place; the preview, the tile in the strip and the export all take them from here. Main thread.
     */
    private val filterValues = HashMap<String, Deferred<Result<Map<String, Int>>>>()

    /** The filters whose last measurement failed: what is on screen lacks their sliders. Main thread. */
    private val unmeasured = HashSet<String>()

    /** Measures the photo for a filter's sliders. Tests, which have no GPU, put their own here. */
    internal var computeFilterValues: suspend (Bitmap, FilterModel) -> Map<String, Int> = ::measureFilterValues

    /**
     * The edit as it is rendered: [state] with the sliders its filter computes for the open photo in the place of
     * Auto's ([withFilterValues]). Throws [RenderException] when the photo cannot be measured; the next call tries again.
     */
    private suspend fun shownState(state: EditState): EditState {
        val key = state.filter ?: return state
        if (state.filterStrength == 0 || draft == null) return state
        val model = filterModel(key) ?: return state
        val job = filterValues[key] ?: viewModelScope.async {
            runCatching {
                // Without the preview (memory was short) the session copy is decoded again at the same size.
                val source = originalBitmap ?: withContext(io) { decode(store.sourceFile, PREVIEW_LONG_EDGE) }
                computeFilterValues(source, model)
            }.recoverCatching { e -> throw if (e is OutOfMemoryError) RenderException("not enough memory to measure the photo") else e }
        }.also { filterValues[key] = it }
        val values = job.await().getOrElse { e ->
            if (filterValues[key] === job) filterValues.remove(key)
            unmeasured += key
            throw e
        }
        if (unmeasured.remove(key)) {
            remeasured++
            thumbnails.retryFailed()
        }
        return state.withFilterValues(values)
    }

    /** [computeFilterValues] on the GPU, on the preview thread: the photo is measured without any edit. */
    private suspend fun measureFilterValues(source: Bitmap, model: FilterModel): Map<String, Int> = withContext(gl) {
        val size = ImageSize(source.width, source.height)
        val start = System.nanoTime()
        glRenderer().measuring(source) { measure ->
            model.compute(Primaries.of(source.colorSpace)) { requested ->
                val state = requested.entries.fold(EditState()) { s, (key, v) -> Adjustment.ofKey(key)?.let { s.with(it, v) } ?: s }
                measure(state.toRenderParams(size, angleAndCrop = false))
            }.values
        }.also {
            if (Log.isLoggable(PERF_TAG, Log.DEBUG)) Log.d(PERF_TAG, perfLine("filter values=%.1f ms", (System.nanoTime() - start) / 1e6))
        }
    }

    /**
     * A choice on the settings page: kept for every photo. The open one follows it too, but keeps what was changed
     * for it alone under "Format and size".
     */
    fun choose(next: Preferences) {
        // Debug only: the quality slider changes it with every step.
        Debug.log.debug("settings", "settings.changed", "quality" to next.quality.toString(),
            "remove_location" to next.removeLocation, "own_folder" to (next.folder != CopyFolder.DEFAULT))
        val before = preferences
        settings.save(next)
        preferences = next
        val old = before.folder
        if (next.folder != old) {
            // The same tree under another name keeps its grant.
            if (old is CopyFolder.Picked && old.key != next.folder.key) PickedFolders.release(getApplication(), old)
            folderAvailable = true
            checkFolder()
        }
        if (next.quality != before.quality) options = options.copy(quality = next.quality)
        if (next.removeLocation != before.removeLocation) options = options.copy(removeLocation = next.removeLocation)
    }

    /** The answer of the folder picker; null when the person left it. */
    fun pickFolder(tree: Uri?) {
        if (tree == null) return
        viewModelScope.launch {
            val folder = withContext(io) { PickedFolders.adopt(getApplication(), tree) }
            choose(preferences.copy(folder = folder))
            // Picking the folder in use again renews its grant, which [choose] does not see.
            checkFolder()
        }
    }

    /** Looks whether the picked folder is still there: it can go, or lose its grant, while Fructus is away. */
    fun checkFolder() {
        val folder = preferences.folder as? CopyFolder.Picked
        if (folder == null) {
            folderAvailable = true
            exportSheet = exportSheet?.copy(folderAvailable = true)
            return
        }
        viewModelScope.launch {
            val found = withContext(io) { PickedFolders.available(getApplication(), folder) }
            if (preferences.folder != folder) return@launch
            folderAvailable = found
            exportSheet = exportSheet?.copy(folderAvailable = found)
        }
    }

    /** [computeAuto] on the GPU, on the preview thread. */
    private suspend fun measureAuto(source: Bitmap, state: EditState): Map<String, Int> {
        val sourceFile = store.sourceFile
        val bias = withContext(io) { exposureBiasEv(sourceFile) }
        return withContext(gl) {
            // The system raises the clock only after work it is told ran late, and a tap is over before a
            // report of its own could help: so each tap opens with how long the last one took, against a
            // goal no tap meets. The boost ends by itself when no further report follows.
            if (!autoPaceAsked) {
                autoPaceAsked = true
                autoPace = runCatching {
                    getApplication<Application>().getSystemService(PerformanceHintManager::class.java)
                        ?.createHintSession(intArrayOf(Process.myTid()), AUTO_GOAL_NS)
                }.getOrNull()
            }
            autoPace?.reportActualWorkDuration(lastAutoNs)
            val rules = autoRules
            val zeroed = state.withZeroed(Auto.OWNED)
            val size = ImageSize(source.width, source.height)
            val renderer = glRenderer()
            val start = System.nanoTime()
            var measureNs = 0L
            // One measuring session: the photo is uploaded once for all the measure images of this tap, and
            // the GPU starts on the second one as soon as the rules know the values its first passes need.
            val values = renderer.measuring(source) { measure ->
                fun params(requested: Map<String, Int>) =
                    requested.entries.fold(zeroed) { s, (key, v) -> Adjustment.ofKey(key)?.let { s.with(it, v) } ?: s }
                        .toRenderParams(size, angleAndCrop = false)
                rules.compute(
                    state,
                    primaries = Primaries.of(source.colorSpace),
                    exposureBiasEv = bias,
                    gainMap = source.hasGainmap(),
                    prepare = { requested ->
                        val t = System.nanoTime()
                        measure.prepare(params(requested))
                        measureNs += System.nanoTime() - t
                    },
                    measure = { requested ->
                        val t = System.nanoTime()
                        measure(params(requested)).also { measureNs += System.nanoTime() - t }
                    },
                )
            }
            val totalNs = System.nanoTime() - start
            lastAutoNs = maxOf(totalNs, AUTO_GOAL_NS + 1)
            if (perfLog) {
                Log.d(PERF_TAG, perfLine("auto measure=%.1f ms compute=%.1f ms", measureNs / 1e6, (totalNs - measureNs) / 1e6))
            }
            values
        }
    }

    /** The outcome of Auto was shown. */
    fun autoOutcomeShown() {
        autoOutcome = null
    }

    /** How a render reached the screen. */
    private sealed interface Shown {
        class OnSurface(val size: IntSize) : Shown
        class AsBitmap(val image: ImageBitmap) : Shown
    }

    /** Told the parameters of every preview render; a test without a GPU reads what would be drawn. */
    internal var onPreviewRender: (RenderParams) -> Unit = {}

    private suspend fun render(source: Bitmap, params: RenderParams, draft: Boolean): Shown =
        withContext(gl) {
            onPreviewRender(params)
            try {
                val r = glRenderer()
                if (previewPath != PreviewPath.BITMAP && r.hasDisplay) {
                    val drawn = r.renderLiveSurface(source, params, draft = draft)
                    if (drawn != null) {
                        val s = drawn.stats
                        if (perfLog) {
                            Log.d(PERF_TAG, perfLine("surface render=%.1f ms passes drawn=%d cached=%d", s.renderMs, s.drawn, s.reused))
                        }
                        return@withContext Shown.OnSurface(IntSize(drawn.width, drawn.height))
                    }
                    // Not drawn: a source the surface cannot show, or a failure; the bitmap path takes over.
                    r.displayFailure?.let { if (handoff.leaving) Log.d(PERF_TAG, "frame lost with its surface: $it") else failSurface(it) }
                }
                val frame = r.renderLive(source, params, draft = draft)
                val s = frame.stats
                if (perfLog) {
                    Log.d(PERF_TAG, perfLine("preview render=%.1f ms copy=%.1f ms passes drawn=%d cached=%d", s.renderMs, s.copyMs, s.drawn, s.reused))
                }
                // Hands the pixels to the GPU now, between two frames, instead of inside the frame that first draws them.
                frame.bitmap.prepareToDraw()
                Shown.AsBitmap(frame.bitmap.asImageBitmap())
            } catch (e: RenderException) {
                Log.e(TAG, "preview render failed; showing the unedited image", e)
                reportOnce("preview.failed", e)
                Shown.AsBitmap(source.asImageBitmap())
            }
        }

    /** "133 kB" with a non-breaking space, so number and unit never part at a line end. */
    private fun sizeText(bytes: Long): String =
        Formatter.formatShortFileSize(getApplication(), bytes).replace(' ', '\u00A0')

    /** Opens the export sheet and starts the export in the background. */
    fun openExport() {
        val d = draft ?: return
        controller.commitPending()
        val format = withFormat()
        exportSheet = ExportSheetState(
            format = format,
            options = options,
            folder = preferences.folder,
            folderAvailable = folderAvailable,
            sizeText = null,
            failed = false,
            replace = ReplaceState.Checking,
            copyAndDelete = false,
            busy = false,
            originalSizeText = sizeText(store.sourceFile.length()),
        )
        startExport()
        checkFolder()
        viewModelScope.launch { updateReplaceState(format) }
    }

    /** What the sheet may offer on the source right now: replace, the trash, whether the file holds a location. */
    private suspend fun updateReplaceState(format: ImageFormat?) {
        val app = getApplication<Application>()
        val ref = draft?.source
        val (state, located) = withContext(io) {
            val bytes = runCatching { store.sourceFile.readBytes() }.getOrNull()
            val hidden = bytes != null && Codec.locationHidden(bytes)
            val access = app.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
            val s = ref?.let {
                SourceAccess.state(app, it, sameFormat = format != ImageFormat.HEIF,
                    // A location that is to go anyway needs no access and is no loss.
                    locationHidden = hidden && !options.removeLocation).copy(locationAccess = access)
            }
            s to Pair(bytes != null && Codec.hasLocation(bytes), hidden)
        }
        val replace = if (state == null) ReplaceState.Unavailable(null) else when (val a = TargetPolicy.replace(state)) {
            SourceAction.Direct -> ReplaceState.Direct
            SourceAction.AfterPrompt -> ReplaceState.AfterPrompt
            SourceAction.AskLocation -> ReplaceState.AskLocation
            is SourceAction.Unavailable -> ReplaceState.Unavailable(a.reason)
        }
        val copyAndDelete = state != null && TargetPolicy.offersCopyAndDelete(state)
        exportSheet = exportSheet?.copy(replace = replace, copyAndDelete = copyAndDelete,
            hasLocation = located.first, removesHidden = located.second && preferences.removeLocation)
    }

    /**
     * The page "Format and size" opened: export the presets that are not picked too, so that each
     * shows its size before the person picks.
     */
    fun formatPageOpened() {
        val d = draft ?: return
        val wanted = otherPresets()
        presets = wanted
        val jobs = wanted.map { it to exports.get(editOf(d), it) }
        exports.trim((wanted + options).toSet())
        jobs.forEach { (opts, job) ->
            viewModelScope.launch {
                val file = job.await().file ?: return@launch
                // A choice made meanwhile asks for other sizes.
                if (opts !in presets) return@launch
                val size = sizeText(file.bytes)
                exportSheet = exportSheet?.let {
                    if (opts.quality == ExportQuality.Optimal) it.copy(optimalSizeText = size) else it.copy(smallerSizeText = size)
                }
            }
        }
    }

    /** Optimal and Smaller as far as they are not picked, with the other options as they are. */
    private fun otherPresets(): List<ExportOptions> =
        listOf(ExportQuality.Optimal, ExportQuality.SMALLER).map { options.copy(quality = it) }.filter { it != options }

    fun closeExport() {
        exportSheet = null
    }

    private fun dropExports() {
        exports.clear()
        exportJob = null
        presets = emptyList()
    }

    /** Drops the exports of the previous image, so nothing of them can be saved under the new one. */
    private fun forgetExport() {
        dropExports()
        // What was picked for one photo ends with it.
        options = preferences.exportOptions
    }

    /** Changes quality, HDR or location for the next export. */
    fun setOptions(next: ExportOptions) {
        val qualityChanged = next.quality != options.quality
        // Whether the original may be replaced can hang on it, when Android hides the location.
        val replaceChanged = next.removeLocation != options.removeLocation && exportSheet?.removesHidden == true
        options = next
        exportSheet = exportSheet?.copy(options = next, sizeText = null, failed = false)
        // Known before the export starts: often the picked one is among them, and none of them is to be stopped then.
        if (qualityChanged) presets = otherPresets()
        startExport()
        if (replaceChanged) {
            exportSheet = exportSheet?.copy(replace = ReplaceState.Checking)
            viewModelScope.launch { updateReplaceState(withFormat()) }
        }
        if (qualityChanged) formatPageOpened()
    }

    /** "Save as copy": a new image in the chosen folder. */
    fun saveCopy() = action { file ->
        val folder = preferences.folder
        val copy = withContext(io) { Targets.saveCopyTo(getApplication(), file.file, file.name, file.mimeType, folder) }
        lastSaved = copy.uri
        markExported()
        val kept = copy.folder == folder
        folderAvailable = kept
        Debug.log.info("save", "export.saved", "format" to file.format.name, "result" to if (kept) "chosen_folder" else "default_folder")
        messageArgs = listOf(folder.path)
        done(if (kept) R.string.export_saved else R.string.export_saved_fallback)
    }

    /** "Replace original": directly, or after Android's prompt (PLAN 6.7, 8.3). */
    fun replaceOriginal() {
        val uri = draft?.source?.let(SourceAccess::writeTarget) ?: return
        when (exportSheet?.replace) {
            ReplaceState.Direct -> action { file -> replace(uri, file) }
            ReplaceState.AfterPrompt -> request(SystemRequest.Purpose.WRITE) { Targets.writeRequest(getApplication(), uri).intentSender }
            ReplaceState.AskLocation -> exportSheet = exportSheet?.copy(locationDialog = true)
            else -> Unit
        }
    }

    /** Set while Android's question for the location access is to be shown; the activity launches it and clears it. */
    var locationRequest by mutableStateOf(false)
        private set

    fun locationRequestStarted() {
        locationRequest = false
    }

    /** "Continue" in the dialog that explains the question (fq28jk, P1). */
    fun continueLocation() {
        exportSheet = exportSheet?.copy(locationDialog = false)
        locationRequest = true
    }

    /** "Not now": the row stays locked as before. */
    fun declineLocation() {
        exportSheet = exportSheet?.copy(locationDialog = false, replace = ReplaceState.Unavailable(Blocked.LOCATION_HIDDEN))
    }

    /**
     * Android's answer to the location question. Granted: the photo is read again, now with its location, the
     * export starts anew from that and the replace goes on. Denied, or the new read still hides it: locked as before.
     */
    fun onLocationResult(granted: Boolean) {
        val uri = draft?.source?.uri?.let(Uri::parse)
        if (exportSheet == null) return
        if (!granted || uri == null) {
            exportSheet = exportSheet?.copy(replace = ReplaceState.Unavailable(Blocked.LOCATION_HIDDEN))
            return
        }
        exportSheet = exportSheet?.copy(replace = ReplaceState.Checking, busy = true)
        viewModelScope.launch {
            val app = getApplication<Application>()
            val fresh = withContext(io) {
                // A photo picker photo: if the picker still hides the location, try the MediaStore item behind it (reads
                // only work there once Android has given a grant).
                val candidates = listOfNotNull(uri, draft?.source?.let(SourceAccess::writeTarget)).distinct()
                candidates.any { u ->
                    runCatching {
                        app.contentResolver.openInputStream(u)?.use { input ->
                            store.refreshSource(input) { f -> Exporter.decodes(f) && !Codec.locationHidden(f.readBytes()) }
                        } == true
                    }.getOrDefault(false)
                }
            }
            if (!fresh) {
                exportSheet = exportSheet?.copy(replace = ReplaceState.Unavailable(Blocked.LOCATION_HIDDEN), busy = false)
                return@launch
            }
            // The exports so far were made from the source without its location.
            dropExports()
            exportSheet = exportSheet?.copy(sizeText = null, failed = false, busy = false)
            startExport()
            updateReplaceState(withFormat())
            replaceOriginal()
        }
    }

    /** "Share": the system share sheet with the export. */
    fun share() = action { file ->
        val app = getApplication<Application>()
        shareRequest = withContext(io) { Targets.shareIntent(app, file.file, file.name, file.mimeType, app.getString(R.string.export_share)) }
        Debug.log.info("save", "export.shared", "format" to file.format.name)
        markExported()
        exportSheet = null
    }

    fun shareStarted() {
        shareRequest = null
    }

    /** "Copy to clipboard". Android shows its own confirmation with a preview. */
    fun copyToClipboard() = action { file ->
        withContext(io) { Targets.copyToClipboard(getApplication(), file.file, file.name) }
        Debug.log.info("save", "export.copied", "format" to file.format.name)
        markExported()
        exportSheet = null
    }

    /** "Copy and delete screenshot" (PLAN 8.5): copy first; the screenshot goes only after that worked. */
    fun copyAndDeleteScreenshot() = action { file ->
        val app = getApplication<Application>()
        withContext(io) { Targets.copyToClipboard(app, file.file, file.name) }
        markExported()
        val uri = Uri.parse(draft?.source?.uri ?: return@action)
        val trashed = withContext(io) { SourceAccess.hasGrant(app, uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) && Targets.trashDirect(app, uri) }
        Debug.log.info("save", "screenshot.copied", "result" to if (trashed) "trashed" else "asked")
        if (trashed) done(R.string.export_screenshot_trashed)
        else request(SystemRequest.Purpose.TRASH) { Targets.trashRequest(app, uri).intentSender }
    }

    /** Result of a [systemRequest]: [granted] is RESULT_OK. */
    fun onSystemResult(granted: Boolean) {
        val r = systemRequest ?: return
        systemRequest = null
        when (r.purpose) {
            SystemRequest.Purpose.WRITE -> if (granted) {
                val uri = draft?.source?.let(SourceAccess::writeTarget) ?: return
                action { file -> replace(uri, file) }
            } else exportSheet = exportSheet?.copy(busy = false)
            SystemRequest.Purpose.TRASH -> done(if (granted) R.string.export_screenshot_trashed else R.string.export_screenshot_kept)
        }
    }

    private suspend fun replace(uri: Uri, file: ExportedFile) {
        val app = getApplication<Application>()
        val result = withContext(io) {
            val backup = journal.backup.also { it.parentFile?.mkdirs() }
            // The source as it is now; after an earlier replace it differs from the session copy.
            val copied = try {
                app.contentResolver.openInputStream(uri)?.use { input -> backup.outputStream().use { input.copyTo(it) } } != null
            } catch (e: Exception) {
                false
            }
            if (!copied) store.sourceFile.copyTo(backup, overwrite = true)
            // From here the source can be half written if the process dies; the next start puts the backup back.
            journal.begin(uri.toString())
            val r = try {
                SafeReplace(Exporter::decodes).replace(file.file, backup, SourceAccess.Target(app.contentResolver, uri))
            } finally {
                journal.end()
            }
            if (r == ReplaceResult.Replaced) {
                // Kept for Undo until the next replace or a new image.
                val keep = File(file.file.parentFile, "before-replace")
                backup.renameTo(keep)
                replaced = uri to keep
            } else {
                backup.delete()
            }
            r
        }
        when (result) {
            ReplaceResult.Replaced -> {
                Debug.log.info("save", "replace.end", "result" to "replaced")
                lastSaved = uri
                markExported()
                done(R.string.export_replaced)
                canUndoReplace = true
            }
            is ReplaceResult.NotWritten, is ReplaceResult.RolledBack -> {
                Log.w(TAG, "replace failed: $result")
                Debug.log.error("save", "replace.end", "result" to result.logName, error = result.failureCause)
                done(R.string.export_replace_failed)
            }
            is ReplaceResult.Damaged -> {
                Log.e(TAG, "replace failed and the original could not be restored: $result")
                Debug.log.error("save", "replace.end", "result" to result.logName, error = result.failureCause)
                done(R.string.export_replace_damaged)
            }
        }
    }

    /** The snackbar for "Original replaced." is gone; Undo is no longer offered. */
    fun undoReplaceExpired() {
        canUndoReplace = false
        // The session was discarded while Undo was still offered: its copy of the source goes now.
        if (draft == null) replaced?.let { (_, before) ->
            replaced = null
            viewModelScope.launch(io) { before.delete() }
        }
    }

    /** Undo of "Replace original": writes the source as it was back, checked like the replace. */
    fun undoReplace() {
        canUndoReplace = false
        val (uri, before) = replaced ?: return
        viewModelScope.launch {
            val app = getApplication<Application>()
            val result = withContext(io) {
                val current = File(before.parentFile, "undo-current")
                try {
                    app.contentResolver.openInputStream(uri)?.use { input -> current.outputStream().use { input.copyTo(it) } }
                        ?: return@withContext ReplaceResult.NotWritten(null)
                    SafeReplace(Exporter::decodes).replace(before, current, SourceAccess.Target(app.contentResolver, uri))
                } catch (e: Exception) {
                    ReplaceResult.NotWritten(e)
                } finally {
                    current.delete()
                }
            }
            if (result == ReplaceResult.Replaced) {
                before.delete()
                replaced = null
                message = R.string.export_replace_undone
            } else {
                Log.w(TAG, "undo of replace failed: $result")
                Debug.log.error("save", "replace.undo_failed", "result" to result.logName, error = result.failureCause)
                message = R.string.export_undo_failed
            }
        }
    }

    /** Runs [block] with the finished export; one action at a time, the sheet shows it is busy. */
    private fun action(block: suspend (ExportedFile) -> Unit) {
        val sheet = exportSheet ?: return
        if (sheet.busy) return
        exportSheet = sheet.copy(busy = true)
        actionJob = viewModelScope.launch {
            val file = exportJob?.await()?.file
            if (file == null) {
                exportSheet = exportSheet?.copy(busy = false)
                return@launch
            }
            try {
                block(file)
            } catch (e: Exception) {
                Log.w(TAG, "export action failed", e)
                Debug.log.error("save", "export.action_failed", error = e)
                val noSpace = Failures.kindOf(e) == FailureKind.SPACE || getApplication<Application>().cacheDir.usableSpace < 64L shl 20
                done(if (noSpace) R.string.export_save_space else R.string.export_action_failed)
            }
        }
    }

    private fun request(purpose: SystemRequest.Purpose, sender: () -> IntentSender) {
        try {
            systemRequest = SystemRequest(sender(), purpose)
        } catch (e: Exception) {
            Log.w(TAG, "system request failed", e)
            Debug.log.warn("save", "system.request_failed", "action" to purpose.name, error = e)
            done(if (purpose == SystemRequest.Purpose.TRASH) R.string.export_screenshot_kept else R.string.export_replace_failed)
        }
    }

    private fun done(@StringRes text: Int) {
        exportSheet = null
        message = text
    }

    private fun withFormat(): ImageFormat? = try {
        store.sourceFile.inputStream().use { ImageFormat.detect(it) }
    } catch (e: IOException) {
        null
    }

    private fun startExport() {
        val d = draft ?: return
        val job = exports.get(editOf(d), options)
        exportJob = job
        exports.trim((presets + options).toSet())
        viewModelScope.launch {
            val outcome = job.await()
            // The export may go on as the other quality while the sheet acts on a new one.
            if (exportJob === job) showExport(outcome)
        }
    }

    /** What an export is made from besides its options: another image or edit needs a new one. */
    private fun editOf(d: Draft): Any = d.session to controller.live

    /** Renders the full-size picture of an export. Tests, which have no GPU, put their own here. */
    internal var renderExport: suspend (Bitmap, RenderParams) -> Bitmap = { bitmap, params ->
        withContext(gl) {
            val r = renderer ?: GlesRenderer(getApplication<Application>().assets).also { renderer = it }
            // The export needs the memory the live preview keeps; the next preview render fills it again.
            r.releasePreviewCaches()
            r.render(BitmapTileSource(bitmap), params).output
        }
    }

    /** Exports the open photo as it is edited now, with the sliders its filter computes taken from the same place as the preview's. */
    private fun exportOf(opts: ExportOptions, name: String): Deferred<ExportOutcome> {
        val d = checkNotNull(draft) { "an export needs an open photo" }
        val live = controller.live
        // Asked for here, on the main thread and while [d] is the open photo; a failure fails the export.
        val seen = viewModelScope.async { runCatching { shownState(live) } }
        return viewModelScope.async(exportIo) { runExport(d, seen, opts, name, live.isDefault) }
    }

    /**
     * Deletes the files of the export [name] once no action reads them. On the export slot, so that an export that
     * was cancelled while it wrote is through before.
     */
    private fun deleteExport(name: String) {
        val reader = actionJob
        viewModelScope.launch {
            reader?.join()
            withContext(exportIo) {
                File(getApplication<Application>().cacheDir, CacheCleaner.EXPORT).listFiles()
                    ?.filter { it.name.substringBefore('.') == name }?.forEach { it.delete() }
            }
        }
    }

    private suspend fun runExport(
        d: Draft, seen: Deferred<Result<EditState>>, opts: ExportOptions, name: String, unchanged: Boolean,
    ): ExportOutcome = try {
        val started = SystemClock.elapsedRealtime()
        val state = seen.await().getOrThrow()
        val file = exporter.export(store.sourceFile, d.sourceName, { size -> state.toRenderParams(size) }, opts, name, unchanged, renderExport)
        Debug.log.info("export", "export.rendered", "format" to file.format.name, "dur_ms" to SystemClock.elapsedRealtime() - started)
        ExportOutcome(file)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        // OutOfMemoryError included: the person gets a reason instead of a crash (T-MEM-1, T-SEC-1).
        Log.w(TAG, "export failed", e)
        Debug.log.error("export", "export.failed", "failure" to Failures.kindOf(e).name, error = e)
        ExportOutcome(null, Failures.kindOf(e))
    }

    private fun showExport(outcome: ExportOutcome) {
        val sheet = exportSheet ?: return
        val file = outcome.file
        exportSheet = if (file == null) sheet.copy(failed = true, failure = outcome.failure, sizeText = null)
        else sheet.copy(failed = false, failure = null, sizeText = sizeText(file.bytes), canKeepHdr = file.canKeepHdr, note = file.note)
    }

    override fun onCleared() {
        glThread.execute {
            renderer?.close()
            autoPace?.close()
        }
        glThread.shutdown()
    }

    private companion object {
        const val TAG = "Fructus"
        fun versionName(app: Application): String =
            runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"

        const val KEY_EDITOR = "editor_open"
        const val KEY_SETTINGS = "settings_open"

        /** What the system is told an Auto tap should take: less than any tap does, so it always asks for speed. */
        const val AUTO_GOAL_NS = 20_000_000L

        /** The application the housekeeping ran for; it runs once per process. */
        val startedFor = java.util.concurrent.atomic.AtomicReference<Application?>(null)
        const val THUMB_EDGE = 192

        /** How long the render of a turn waits in the crop area: the spin of the crop canvas (220 ms) and a few frames. */
        const val CROP_TURN_RENDER_DELAY_MS = 260L

        /** Preview long edge never shrinks below this under memory pressure. */
        const val MIN_PREVIEW_EDGE = 512

        /**
         * [decode] for a file that just arrived: says why it failed. Empty or unknown content is "not supported",
         * a known format that does not decode is "damaged", too many pixels is "too large".
         */
        fun decodeChecked(file: File, edge: Int): Bitmap {
            if (file.length() == 0L) throw ImageFailure(FailureKind.CORRUPT, null)
            if (file.inputStream().use { ImageFormat.detect(it) } == null) throw ImageFailure(FailureKind.UNSUPPORTED, null)
            try {
                return decode(file, edge)
            } catch (e: IOException) {
                throw if (Failures.kindOf(e) == FailureKind.OTHER) ImageFailure(FailureKind.CORRUPT, e) else e
            }
        }

        private fun hasSecurityCause(error: Throwable): Boolean =
            generateSequence(error) { it.cause }.take(8).any { it is SecurityException }

        /** The snackbar text for a failed open. */
        @StringRes
        fun openError(app: Application, e: Throwable): Int = when (Failures.kindOf(e)) {
            FailureKind.TOO_LARGE -> R.string.error_too_large
            FailureKind.MEMORY -> R.string.error_memory
            FailureKind.SPACE -> R.string.error_space
            FailureKind.UNREADABLE -> R.string.error_read
            FailureKind.UNSUPPORTED -> R.string.error_format
            FailureKind.CORRUPT -> R.string.error_corrupt
            FailureKind.OTHER -> if (app.filesDir.usableSpace < 64L shl 20) R.string.error_space else R.string.error_corrupt
        }

        /**
         * Decodes [file] upright (EXIF applied by ImageDecoder) with the long edge at most [edge].
         * A broken file ends as [IOException], never as a crash, whatever the decoder throws.
         */
        fun decode(file: File, edge: Int): Bitmap = try {
            decodeUnchecked(file, edge)
        } catch (e: ImageTooLargeException) {
            throw e
        } catch (e: RuntimeException) {
            throw IOException("cannot decode $file", e)
        }

        private fun decodeUnchecked(file: File, edge: Int): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                // A decompression bomb stops here, before anything is allocated (T-SEC-1).
                if (ImageLimits.tooManyPixels(w, h)) throw ImageTooLargeException(w, h)
                val f = edge.toFloat() / maxOf(w, h)
                if (f < 1f) decoder.setTargetSize(maxOf(1, (w * f).toInt()), maxOf(1, (h * f).toInt()))
            }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }
}

/** A system prompt the activity launches with StartIntentSenderForResult. */
class SystemRequest(val sender: IntentSender, val purpose: Purpose) {
    enum class Purpose { WRITE, TRASH }
}
