// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import de.wg.fructus.ui.EditorScreen
import de.wg.fructus.ui.FructusTheme
import de.wg.fructus.ui.StartScreen

/** The only activity: start view and editor. */
class MainActivity : ComponentActivity() {
    private val model: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { FructusTheme { FructusApp(model) } }
    }

    override fun onStop() {
        model.commitPending()
        super.onStop()
    }
}

@Composable
private fun FructusApp(model: EditorViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.open(uri)
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.open(uri)
    }
    val message = model.message
    val text = message?.let { stringResource(it) }
    LaunchedEffect(message) {
        if (text != null) {
            model.message = null
            snackbar.showSnackbar(text)
        }
    }
    when (model.screen) {
        Screen.START -> StartScreen(
            draft = model.draftCard,
            onPickPhoto = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onOpenFile = { openFile.launch(arrayOf("image/*")) },
            onContinue = model::openDraft,
            snackbar = snackbar,
        )
        Screen.EDITOR -> {
            BackHandler(onBack = model::close)
            EditorScreen(
                controller = model.controller,
                original = model.original,
                preview = model.preview,
                onClose = model::close,
                onDone = { model.message = R.string.editor_done_later },
                snackbar = snackbar,
            )
        }
    }
}
