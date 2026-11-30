// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.app.Activity
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableStateOf
import de.wg.fructus.probe.ProbeLog.Outcome
import kotlin.concurrent.thread

/**
 * Receives images by VIEW, EDIT and SEND. Logs what arrived (RECV) and then, depending on the
 * mode set from the computer, one more measurement: write, trash, write-request or p09.
 */
class ReceiveActivity : ComponentActivity() {
    private val lines = mutableStateOf(emptyList<String>())
    private var pendingUri: Uri? = null

    private val trashRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ProbeLog.append(this, "P12-trash-request", Outcome.VERIFIED)
        } else {
            ProbeLog.append(this, "P12-trash-request", Outcome.BLOCKED, note = "declined")
        }
        refresh()
    }

    private val writeRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        onWriteRequestResult(result)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            thread(name = "probe-receive") {
                measure()
                runOnUiThread { refresh() }
            }
        }
        refresh()
        setContent { ResultsScreen(lines.value) }
    }

    @WorkerThread
    private fun measure() {
        val mode = ProbeLog.mode(this)
        val uri = SourceInspector.sourceUri(intent)
        val facts = SourceInspector.inspect(this, intent, uri)
        facts["mode"] = mode
        val received = facts["read_ok"] == true && facts["copy_ok"] == true
        ProbeLog.append(this, "RECV", if (received) Outcome.VERIFIED else Outcome.REFUTED, facts)
        if (uri == null || mode == "observe") return
        when (mode) {
            "write" -> measureWrite(uri, facts)
            "trash" -> measureTrash(uri)
            "write-request" -> measureWriteRequest(uri, facts)
            "p09" -> measureP09(uri, facts)
        }
        ProbeLog.resetMode(this)
    }

    @WorkerThread
    private fun measureWrite(uri: Uri, facts: Map<String, Any?>) {
        if (facts["write_grant"] != true) {
            ProbeLog.append(this, "P12-write", Outcome.REFUTED, note = "no write grant")
            return
        }
        val result = SourceInspector.writeSameBytes(this, uri)
        val ok = result["write_ok"] == true && result["sha_equal"] == true
        ProbeLog.append(this, "P12-write", if (ok) Outcome.VERIFIED else Outcome.REFUTED, result)
    }

    @WorkerThread
    private fun measureTrash(uri: Uri) {
        val updated = try {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }
            contentResolver.update(uri, values, null)
        } catch (e: SecurityException) {
            0
        }
        if (updated > 0) {
            ProbeLog.append(this, "P12-trash", Outcome.VERIFIED, mapOf("direct" to true))
            return
        }
        ProbeLog.append(this, "P12-trash", Outcome.REFUTED, mapOf("direct" to false))
        try {
            val pending = MediaStore.createTrashRequest(contentResolver, listOf(uri), true)
            runOnUiThread { trashRequest.launch(IntentSenderRequest.Builder(pending.intentSender).build()) }
        } catch (e: Exception) {
            ProbeLog.append(this, "P12-trash-request", Outcome.BLOCKED, mapOf("error" to e.javaClass.name))
        }
    }

    @WorkerThread
    private fun measureWriteRequest(uri: Uri, facts: Map<String, Any?>) {
        if (facts["write_grant"] == true) {
            ProbeLog.append(this, "P13", Outcome.BLOCKED, note = "write grant present, no request needed")
            return
        }
        if (facts["uri_kind"] != "media") {
            ProbeLog.append(this, "P13", Outcome.BLOCKED, mapOf("uri_kind" to facts["uri_kind"]), "not a media uri")
            return
        }
        try {
            pendingUri = uri
            val pending = MediaStore.createWriteRequest(contentResolver, listOf(uri))
            runOnUiThread { writeRequest.launch(IntentSenderRequest.Builder(pending.intentSender).build()) }
        } catch (e: Exception) {
            ProbeLog.append(this, "P13", Outcome.BLOCKED, mapOf("error" to e.javaClass.name))
        }
    }

    private fun onWriteRequestResult(result: ActivityResult) {
        val uri = pendingUri ?: SourceInspector.sourceUri(intent)
        if (result.resultCode != Activity.RESULT_OK || uri == null) {
            ProbeLog.append(this, "P13", Outcome.BLOCKED, note = "declined")
            refresh()
        } else {
            thread(name = "probe-write") {
                val write = SourceInspector.writeSameBytes(this, uri) + ("prompts" to 1)
                val ok = write["write_ok"] == true && write["sha_equal"] == true
                ProbeLog.append(this, "P13", if (ok) Outcome.VERIFIED else Outcome.REFUTED, write)
                runOnUiThread { refresh() }
            }
        }
    }

    @WorkerThread
    private fun measureP09(uri: Uri, facts: Map<String, Any?>) {
        ProbeLog.saveP09Uri(this, uri)
        if (facts["read_ok"] == true) {
            ProbeLog.append(this, "P09-received", Outcome.VERIFIED)
        } else {
            ProbeLog.append(this, "P09-received", Outcome.BLOCKED, note = "no read access from the start")
        }
    }

    private fun refresh() {
        lines.value = ProbeLog.lines(this)
    }
}
