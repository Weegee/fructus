// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import de.wg.debuglog.DebugLog
import de.wg.fructus.R
import de.wg.fructus.SHARED_LOG_NAME
import de.wg.fructus.io.Targets
import de.wg.fructus.sharedDebugLog
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The log goes to the share sheet the way an exported photo does. */
private fun shareLog(context: Context, log: DebugLog, title: String): Intent {
    val whole = File(context.cacheDir, SHARED_LOG_NAME)
    return try {
        whole.outputStream().use(log::writeTo)
        Targets.shareIntent(context, whole, SHARED_LOG_NAME, "text/plain", title)
    } finally {
        whole.delete()
    }
}

/** The debug log in the settings: whether it runs, what it leaves out, and taking it along or deleting it. */
@Composable
internal fun DebugLogRows(log: DebugLog, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember(log) { mutableStateOf(log.enabled) }
    var redact by remember(log) { mutableStateOf(log.redact) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val saved = stringResource(R.string.debug_log_saved)
    val saveFailed = stringResource(R.string.debug_log_save_failed)
    val shareFailed = stringResource(R.string.debug_log_share_failed)
    val deleted = stringResource(R.string.debug_log_deleted)
    val shareTitle = stringResource(R.string.debug_log_share_title)
    fun say(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            scope.launch {
                val done = withContext(Dispatchers.IO) {
                    runCatching { checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use(log::writeTo) }
                }
                done.onFailure { log.warn("log", "log.save_failed", error = it) }
                say(if (done.isSuccess) saved else saveFailed)
            }
        }
    }

    Toggle(stringResource(R.string.debug_log_title), stringResource(R.string.debug_log_detail), enabled, Modifier.testTag("debug-log")) {
        log.enabled = it
        enabled = it
    }
    Toggle(
        stringResource(R.string.debug_log_redact_title),
        stringResource(R.string.debug_log_redact_detail),
        redact,
        Modifier.testTag("debug-log-redact"),
    ) {
        log.redact = it
        redact = it
        // A copy made for sharing may hold the private lines the log just dropped.
        if (it) sharedDebugLog(context.cacheDir).delete()
    }
    Entry(stringResource(R.string.debug_log_save_title), stringResource(R.string.debug_log_save_detail), Modifier.testTag("debug-log-save")) {
        runCatching { save.launch("fructus-debug-${LocalDate.now()}.jsonl") }.onFailure {
            log.warn("log", "log.save_failed", error = it)
            say(saveFailed)
        }
    }
    Entry(shareTitle, stringResource(R.string.debug_log_share_detail), Modifier.testTag("debug-log-share")) {
        scope.launch {
            runCatching {
                context.startActivity(withContext(Dispatchers.IO) { shareLog(context, log, shareTitle) })
            }.onFailure {
                log.warn("log", "log.share_failed", error = it)
                say(shareFailed)
            }
        }
    }
    Entry(stringResource(R.string.debug_log_delete_title), stringResource(R.string.debug_log_delete_detail), Modifier.testTag("debug-log-delete")) {
        asking = true
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.debug_log_delete_question)) },
            text = { Text(stringResource(R.string.debug_log_delete_consequence)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        log.clear()
                        sharedDebugLog(context.cacheDir).delete()
                        say(deleted)
                    },
                    modifier = Modifier.testTag("debug-log-delete-confirm"),
                ) { Text(stringResource(R.string.debug_log_delete_confirm)) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.language_cancel)) } },
        )
    }
}
