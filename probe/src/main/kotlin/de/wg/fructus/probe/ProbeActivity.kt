// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.FileProvider
import de.wg.fructus.probe.ProbeLog.Outcome
import java.io.File
import kotlin.concurrent.thread

/**
 * Launcher of the probe. Runs one task given as `--es task NAME` from the computer:
 * clip, picker, saf or recheck. Without a task it only shows the measurements.
 */
class ProbeActivity : ComponentActivity() {
    private val lines = mutableStateOf(emptyList<String>())

    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        logPicked("P15-picker", uri)
    }

    private val saf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        logPicked("P15-saf", uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) runTask(intent)
        refresh()
        setContent { ResultsScreen(lines.value) }
    }

    /** The activity is singleTop: a task sent while it is in front arrives here, not in onCreate. */
    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runTask(intent)
        refresh()
    }

    private fun runTask(intent: Intent) {
        when (intent.getStringExtra("task")) {
            "clip" -> inBackground { setClip() }
            "picker" -> picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            "saf" -> saf.launch(arrayOf("image/*"))
            "recheck" -> inBackground { recheck() }
        }
    }

    private fun inBackground(block: () -> Unit) {
        thread(name = "probe-task") {
            block()
            runOnUiThread { refresh() }
        }
    }

    @WorkerThread
    private fun setClip() {
        try {
            val dir = File(cacheDir, "clip").apply { mkdirs() }
            val file = File(dir, "probe.png")
            val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
            val paint = Paint().apply {
                shader = LinearGradient(0f, 0f, 256f, 256f, 0xFFE0592A.toInt(), 0xFF2A7FE0.toInt(), Shader.TileMode.CLAMP)
            }
            Canvas(bitmap).drawRect(0f, 0f, 256f, 256f, paint)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val uri = FileProvider.getUriForFile(this, "de.wg.fructus.probe.files", file)
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newUri(contentResolver, "Fructus probe", uri))
            ProbeLog.append(this, "P14-clip-set", Outcome.VERIFIED)
        } catch (e: Exception) {
            ProbeLog.append(this, "P14-clip-set", Outcome.REFUTED, mapOf("error" to e.javaClass.name))
        }
    }

    private fun logPicked(point: String, uri: Uri?) {
        inBackground {
            if (uri == null) {
                ProbeLog.append(this, point, Outcome.BLOCKED, note = "nothing picked")
            } else {
                val facts = SourceInspector.inspect(this, Intent(Intent.ACTION_VIEW, uri), uri)
                ProbeLog.append(this, point, if (facts["read_ok"] == true) Outcome.VERIFIED else Outcome.REFUTED, facts)
            }
        }
    }

    @WorkerThread
    private fun recheck() {
        val uri = ProbeLog.loadP09Uri(this)
        if (uri == null) {
            ProbeLog.append(this, "P09-recheck", Outcome.BLOCKED, note = "no uri from mode p09")
            return
        }
        try {
            val read = contentResolver.openInputStream(uri)?.use { it.readNBytes(16).size } ?: error("no input stream")
            ProbeLog.append(this, "P09-recheck", Outcome.VERIFIED, mapOf("bytes" to read))
        } catch (e: SecurityException) {
            ProbeLog.append(this, "P09-recheck", Outcome.REFUTED, mapOf("error" to e.javaClass.name))
        } catch (e: Exception) {
            ProbeLog.append(this, "P09-recheck", Outcome.BLOCKED, mapOf("error" to e.javaClass.name))
        }
    }

    private fun refresh() {
        lines.value = ProbeLog.lines(this)
    }
}
