// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime

/**
 * Writes one JSON line per measurement to files/probe/results.jsonl. Lines never hold file
 * names, full URIs or EXIF values; only the P09 URI is kept in a separate device-only file.
 */
object ProbeLog {
    enum class Outcome { VERIFIED, REFUTED, BLOCKED }

    private val MODES = setOf("observe", "write", "trash", "write-request", "p09")

    private fun dir(context: Context) = File(context.filesDir, "probe")
    private fun results(context: Context) = File(dir(context), "results.jsonl")
    private fun modeFile(context: Context) = File(dir(context), "mode")
    private fun p09File(context: Context) = File(dir(context), "p09-uri")

    @Synchronized
    fun append(
        context: Context,
        point: String,
        outcome: Outcome,
        detail: Map<String, Any?> = emptyMap(),
        note: String? = null,
    ) {
        val details = JSONObject()
        for ((key, value) in detail) {
            details.put(key, toJson(value))
        }
        val line = JSONObject()
            .put("point", point)
            .put("outcome", outcome.name)
            .put("time", OffsetDateTime.now().toString())
            .put("detail", details)
            .put("note", note ?: JSONObject.NULL)
        dir(context).mkdirs()
        results(context).appendText(line.toString() + "\n")
    }

    fun lines(context: Context): List<String> {
        val file = results(context)
        if (!file.exists()) return emptyList()
        return file.readLines().filter { it.isNotBlank() }
    }

    fun mode(context: Context): String {
        val file = modeFile(context)
        val value = if (file.exists()) file.readText().trim() else "observe"
        return if (value in MODES) value else "observe"
    }

    fun resetMode(context: Context) {
        modeFile(context).delete()
    }

    fun saveP09Uri(context: Context, uri: Uri) {
        dir(context).mkdirs()
        p09File(context).writeText(uri.toString())
    }

    fun loadP09Uri(context: Context): Uri? {
        val file = p09File(context)
        if (!file.exists()) return null
        val text = file.readText().trim()
        return if (text.isEmpty()) null else Uri.parse(text)
    }

    private fun toJson(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is String, is Number, is Boolean -> value
        is List<*> -> JSONArray(value.map { it?.toString() })
        else -> value.toString()
    }
}
