// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.wg.fructus.core.io.IncomingIntent
import de.wg.fructus.core.io.Via
import de.wg.fructus.io.PickedFolders
import de.wg.fructus.io.SourceAccess
import de.wg.fructus.ui.EditorScreen
import de.wg.fructus.ui.ExportActions
import de.wg.fructus.ui.ExportSheet
import de.wg.fructus.ui.EXTRA_PREVIEW_PATH
import de.wg.fructus.ui.FructusTheme
import de.wg.fructus.ui.PreviewPath
import de.wg.fructus.ui.StartScreen
import de.wg.fructus.ui.TourController
import de.wg.fructus.ui.TourHost
import de.wg.fructus.ui.WithSettings

/** Intent extra for test tools: the tour does not start by itself. */
private const val EXTRA_NO_TOUR = "de.wg.fructus.extra.NO_TOUR"

/** The only activity: start view and editor. */
class MainActivity : ComponentActivity() {
    private val model: EditorViewModel by viewModels()
    private val tourModel: TourViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Debug.log.info("ui", "ui.create", "restored" to (savedInstanceState != null))
        // A recreated activity (rotation, process death) already holds its image in the draft.
        if (savedInstanceState == null) openFrom(intent) else model.onRecreated()
        chooseDebugPreviewPath(intent)
        setContent { FructusTheme { FructusApp(model, tourModel.tour, ::tourAllowed, ::returnResult, ::leaveEditor) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        chooseDebugPreviewPath(intent)
        openFrom(intent)
    }

    /** The tour never starts by itself under test tools, which could not get past it. */
    private fun tourAllowed(): Boolean = !intent.getBooleanExtra(EXTRA_NO_TOUR, false) &&
        !ActivityManager.isUserAMonkey() && !ActivityManager.isRunningInUserTestHarness()

    /** Debug builds: `--es preview_path surface|bitmap|auto` picks the way the preview reaches the screen. */
    private fun chooseDebugPreviewPath(intent: Intent) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        intent.getStringExtra(EXTRA_PREVIEW_PATH)?.let { model.previewPath = PreviewPath.parse(it) }
    }

    override fun onStart() {
        super.onStart()
        model.checkSession()
        model.restoreAfterTrim()
        model.checkFolder()
    }

    /** Android wants memory back (T-MEM-2): the view model lets go of what it can make again and saves the draft. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        model.onTrimMemory(level)
    }

    /** Opens the image of a VIEW, EDIT or SEND intent from another app (PLAN 8.1). */
    private fun openFrom(intent: Intent) {
        val incoming = SourceAccess.incoming(this, intent) ?: return
        model.open(Uri.parse(incoming.uri), incoming.via, incoming.write, incoming.persistable)
    }

    /**
     * Back and close in the editor: with an image from another app (VIEW, EDIT, SEND), back to
     * that app; opened from the start view, back to it (PLAN 4.1). The draft stays either way.
     */
    private fun leaveEditor() {
        model.close()
        if (SourceAccess.incoming(this, intent) != null) finish()
    }

    /** An app that asked to EDIT gets the saved or replaced image back when Fructus closes. */
    private fun returnResult(uri: Uri) {
        if (intent?.action == IncomingIntent.ACTION_EDIT) {
            setResult(Activity.RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    override fun onStop() {
        model.commitPending()
        super.onStop()
    }
}

@Composable
private fun FructusApp(
    model: EditorViewModel,
    tour: TourController,
    tourAllowed: () -> Boolean,
    onSaved: (Uri) -> Unit,
    onLeaveEditor: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.open(uri, Via.PICKER)
    }
    // The storage access framework grants reading and, where the provider allows, writing.
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.open(uri, Via.DOCUMENT, write = true, persistable = true)
    }
    val systemPrompt = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        model.onSystemResult(result.resultCode == Activity.RESULT_OK)
    }
    val locationAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.onLocationResult(granted)
    }
    val photoAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        model.onPhotoAccessResult(result.values.any { it })
    }
    // Android's folder picker: the grant covers the picked folder only and needs no permission.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> model.pickFolder(uri) }
    val context = LocalContext.current
    val request = model.systemRequest
    LaunchedEffect(request) {
        if (request != null) systemPrompt.launch(IntentSenderRequest.Builder(request.sender).build())
    }
    val askLocation = model.locationRequest
    LaunchedEffect(askLocation) {
        if (askLocation) {
            model.locationRequestStarted()
            locationAccess.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }
    val askPhotos = model.photoAccessRequest
    LaunchedEffect(askPhotos) {
        if (askPhotos) {
            model.photoAccessStarted()
            photoAccess.launch(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        }
    }
    val share = model.shareRequest
    LaunchedEffect(share) {
        if (share != null) {
            model.shareStarted()
            try {
                context.startActivity(share)
            } catch (e: ActivityNotFoundException) {
                model.message = R.string.export_action_failed
            }
        }
    }
    val saved = model.lastSaved
    LaunchedEffect(saved) { if (saved != null) onSaved(saved) }
    val message = model.message
    val text = message?.let { stringResource(it, *model.messageArgs.toTypedArray()) }
    val undo = stringResource(R.string.editor_undo)
    val choosePhoto = stringResource(R.string.start_pick_photo)
    // Showing runs in its own scope: clearing the message restarts this effect, which would
    // otherwise cancel the snackbar the moment it appears.
    val scope = rememberCoroutineScope()
    LaunchedEffect(message) {
        if (text != null) {
            model.message = null
            val withUndo = model.canUndoReplace
            // A new message is the next action: it closes the one on screen (and ends its Undo) instead of queueing behind it.
            snackbar.currentSnackbarData?.dismiss()
            scope.launch {
                if (withUndo) {
                    // "Original replaced." offers Undo until the next action or until the person closes it.
                    val result = snackbar.showSnackbar(
                        text,
                        actionLabel = undo,
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                    if (result == SnackbarResult.ActionPerformed) model.undoReplace() else model.undoReplaceExpired()
                } else if (message == R.string.error_read_no_grant) {
                    // The way out sits in the message: pick the photo with the photo picker, which needs no permission.
                    val result = snackbar.showSnackbar(
                        text,
                        actionLabel = choosePhoto,
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                } else {
                    snackbar.showSnackbar(text)
                }
            }
        }
    }
    // An edit is the next action too: it closes the Undo offer.
    val edited = model.controller.live
    LaunchedEffect(edited) { if (model.canUndoReplace) snackbar.currentSnackbarData?.dismiss() }
    when (model.screen) {
        Screen.START -> StartScreen(
            draft = model.draftCard,
            onPickPhoto = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onOpenFile = { openFile.launch(arrayOf("image/*")) },
            onContinue = model::openDraft,
            onDiscard = model::discardDraft,
            snackbar = snackbar,
        )
        Screen.EDITOR -> {
            BackHandler(onBack = onLeaveEditor)
            // The tour waits for the photo, so that everything it shows can be used.
            val ready = model.original != null
            LaunchedEffect(ready) { if (ready && tourAllowed()) tour.startAutomatic() }
            val replayTour = { model.closeSettings(); tour.replay() }
            val chooseFolder: () -> Unit = {
                try {
                    pickFolder.launch(PickedFolders.startAt(model.preferences.folder))
                } catch (e: ActivityNotFoundException) {
                    // A phone without Android's file picker: the folder stays as it is.
                }
            }
            WithSettings(model.settingsOpen, model.preferences, model::choose, model::closeSettings, replayTour,
                folderAvailable = model.folderAvailable, onPickFolder = chooseFolder) {
                TourHost(tour, onLeftEarly = { model.message = R.string.tour_left_hint }) {
                    EditorScreen(
                        controller = model.controller,
                        original = model.original,
                        preview = model.preview,
                        previewOrientation = model.previewOrientation,
                        previewSurface = model,
                        onAuto = model::auto,
                        autoOutcome = model.autoOutcome,
                        onAutoOutcomeShown = model::autoOutcomeShown,
                        onSettings = model::openSettings,
                        onClose = onLeaveEditor,
                        onDone = model::openExport,
                        snackbar = snackbar,
                        filterThumbnails = model.filterThumbnails.collectAsState().value,
                    )
                }
            }
            model.exportSheet?.let { sheet ->
                ExportSheet(
                    sheet,
                    ExportActions(
                        onDismiss = model::closeExport,
                        onSaveCopy = model::saveCopy,
                        onReplace = model::replaceOriginal,
                        onShare = model::share,
                        onCopy = model::copyToClipboard,
                        onCopyAndDelete = model::copyAndDeleteScreenshot,
                        onOptions = model::setOptions,
                        onFormatPage = model::formatPageOpened,
                        onLocationContinue = model::continueLocation,
                        onLocationDecline = model::declineLocation,
                    ),
                )
            }
        }
    }
}
