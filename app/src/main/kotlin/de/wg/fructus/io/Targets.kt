// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.WorkerThread
import androidx.core.content.FileProvider
import de.wg.fructus.MainActivity
import de.wg.fructus.core.io.ExportNames
import java.io.File
import java.io.IOException

/** Where an export goes: MediaStore, the source, the share sheet, the clipboard (PLAN 8.3, 8.4). */
object Targets {
    /** Cache folders the FileProvider serves (res/xml/file_paths.xml). */
    private const val SHARE_DIR = "share"
    private const val CLIP_DIR = "clip"

    /**
     * Saves [file] as a new MediaStore image in Pictures/Fructus under [name]. The entry stays
     * pending (hidden from galleries) until all bytes are written. Returns its URI.
     */
    @WorkerThread
    fun saveCopy(context: Context, file: File, name: String, mimeType: String): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, ExportNames.COPY_FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore refused a new image")
        try {
            resolver.openOutputStream(uri, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("no output stream for the new image")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** Moves [uri] to the trash without a prompt; works with the screenshot preview's write grant (10.4-6). */
    @WorkerThread
    fun trashDirect(context: Context, uri: Uri): Boolean = try {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }
        context.contentResolver.update(uri, values, null, null) > 0
    } catch (e: SecurityException) {
        false
    }

    /** The system prompt for moving [uri] to the trash. */
    fun trashRequest(context: Context, uri: Uri): PendingIntent =
        MediaStore.createTrashRequest(context.contentResolver, listOf(uri), true)

    /** The system prompt for writing [uri] (MediaStore items without a write grant). */
    fun writeRequest(context: Context, uri: Uri): PendingIntent =
        MediaStore.createWriteRequest(context.contentResolver, listOf(uri))

    /**
     * Copies [file] into the share folder as [name] and returns a share sheet intent. Older
     * shares are removed: the receiving app has read them by the time the next share starts.
     */
    @WorkerThread
    fun shareIntent(context: Context, file: File, name: String, mimeType: String, title: CharSequence): Intent {
        val uri = publish(context, SHARE_DIR, file, name)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            // ClipData gives the share sheet its preview and carries the grant.
            clipData = ClipData.newUri(context.contentResolver, name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title).apply {
            // Fructus refuses its own FileProvider as a source, so it must not offer itself here.
            putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
        }
    }

    /**
     * Puts [file] on the clipboard as [name]. The file stays until the next copy replaces it,
     * because apps read it only when you paste.
     */
    @WorkerThread
    fun copyToClipboard(context: Context, file: File, name: String) {
        val uri = publish(context, CLIP_DIR, file, name)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, name, uri))
    }

    private fun publish(context: Context, folder: String, file: File, name: String): Uri {
        val dir = File(context.cacheDir, folder)
        dir.listFiles()?.forEach { it.delete() }
        dir.mkdirs()
        val target = File(dir, name)
        file.copyTo(target, overwrite = true)
        return FileProvider.getUriForFile(context, SourceAccess.ownAuthority(context), target)
    }
}
