// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Process
import android.provider.OpenableColumns
import androidx.annotation.WorkerThread
import java.io.File
import java.nio.ByteBuffer

/** Measures what an incoming image intent delivers, without logging names or URIs. */
object SourceInspector {
    fun sourceUri(intent: Intent): Uri? =
        intent.data
            ?: intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

    @WorkerThread
    fun inspect(context: Context, intent: Intent, uri: Uri?): MutableMap<String, Any?> {
        val facts = mutableMapOf<String, Any?>(
            "action" to intent.action,
            "intent_type" to intent.type,
            "flags_hex" to "0x%x".format(intent.flags),
        )
        if (uri == null) {
            facts["error"] = "no uri"
            return facts
        }
        val resolver = context.contentResolver
        fun step(block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                facts["error"] = e.javaClass.name
            }
        }
        step {
            facts["authority"] = uri.authority
            facts["uri_kind"] = ImageFacts.uriKind(uri.authority, uri.path)
        }
        step { facts["resolver_type"] = resolver.getType(uri) }
        step { facts["name_pattern"] = ImageFacts.namePattern(queryColumn(context, uri, OpenableColumns.DISPLAY_NAME)) }
        step { facts["size"] = queryColumn(context, uri, OpenableColumns.SIZE)?.toLongOrNull() }
        step {
            facts["read_grant"] = hasGrant(context, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            facts["write_grant"] = hasGrant(context, uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        var bytes: ByteArray? = null
        facts["read_ok"] = false
        step {
            bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            facts["read_ok"] = bytes != null
        }
        val data = bytes ?: return facts
        facts["bytes"] = data.size
        step {
            facts["format"] = ImageFacts.formatOf(data)
            facts["heif_brand"] = ImageFacts.heifBrand(data)
            facts["xmp_markers"] = ImageFacts.xmpMarkers(data)
            facts["mpf"] = ImageFacts.hasMpf(data)
        }
        facts["decode_ok"] = false
        step {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(data))
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            facts["decode_ok"] = true
            facts["width"] = bitmap.width
            facts["height"] = bitmap.height
            facts["color_space"] = bitmap.colorSpace?.name
            facts["has_gainmap"] = bitmap.hasGainmap()
            val gainmap = bitmap.gainmap
            facts["gainmap_width"] = gainmap?.gainmapContents?.width
            facts["gainmap_height"] = gainmap?.gainmapContents?.height
            bitmap.recycle()
        }
        facts["copy_ok"] = false
        step {
            val copy = File(context.filesDir, "probe/session/copy.bin")
            copy.parentFile?.mkdirs()
            copy.writeBytes(data)
            facts["copy_ok"] = ImageFacts.sha256Hex(copy.readBytes()) == ImageFacts.sha256Hex(data)
        }
        return facts
    }

    /** Writes the bytes it reads back to the same URI; the image content does not change. */
    @WorkerThread
    fun writeSameBytes(context: Context, uri: Uri): Map<String, Any?> {
        val result = mutableMapOf<String, Any?>("write_ok" to false, "sha_equal" to false, "error" to null)
        try {
            val resolver = context.contentResolver
            val before = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("no input stream")
            val shaBefore = ImageFacts.sha256Hex(before)
            resolver.openOutputStream(uri, "wt")?.use { it.write(before) } ?: error("no output stream")
            result["write_ok"] = true
            val after = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("no input stream")
            result["sha_equal"] = ImageFacts.sha256Hex(after) == shaBefore
        } catch (e: Exception) {
            result["error"] = e.javaClass.name
        }
        return result
    }

    /** One column of the first row as text; callers must not log the value as it is. */
    private fun queryColumn(context: Context, uri: Uri, column: String): String? =
        context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
            val index = c.getColumnIndex(column)
            if (c.moveToFirst() && index >= 0 && !c.isNull(index)) c.getString(index) else null
        }

    private fun hasGrant(context: Context, uri: Uri, flag: Int): Boolean =
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED
}
