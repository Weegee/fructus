// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.FileProvider
import de.wg.fructus.Debug
import de.wg.fructus.MainActivity
import de.wg.fructus.core.io.CopyFolder
import java.io.File
import java.io.IOException

/** A saved copy: its address and the folder it went to. */
data class SavedCopy(val uri: Uri, val folder: CopyFolder)

/** Where an export goes: MediaStore, a picked folder, the source, the share sheet, the clipboard (PLAN 8.3, 8.4). */
object Targets {
    /** Cache folders the FileProvider serves (res/xml/file_paths.xml). */
    private const val SHARE_DIR = "share"
    private const val CLIP_DIR = "clip"
    private const val TAG = "Fructus"

    /**
     * Saves [file] under [name] in [folder]. When a picked folder does not take it (gone, access revoked, its app
     * fails), the copy goes to Pictures/Fructus instead, so that the export is not lost; the result says where.
     */
    @WorkerThread
    fun saveCopyTo(context: Context, file: File, name: String, mimeType: String, folder: CopyFolder): SavedCopy = when (folder) {
        is CopyFolder.Media -> SavedCopy(saveCopy(context, file, name, mimeType, folder), folder)
        is CopyFolder.Picked -> try {
            SavedCopy(PickedFolders.write(context, folder, file, name, mimeType), folder)
        } catch (e: Exception) {
            Log.w(TAG, "the picked folder did not take the copy: ${e.javaClass.simpleName}")
            Debug.log.warn("save", "export.folder_failed", error = e)
            SavedCopy(saveCopy(context, file, name, mimeType), CopyFolder.DEFAULT)
        }
    }

    /**
     * Saves [file] as a new MediaStore image in [folder] under [name]. The entry stays
     * pending (hidden from galleries) until all bytes are written. Returns its URI.
     */
    @WorkerThread
    fun saveCopy(context: Context, file: File, name: String, mimeType: String, folder: CopyFolder.Media = CopyFolder.DEFAULT): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder.relativePath)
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

    /**
     * Deletes images of this app that a dead process left pending (hidden from galleries) in [saveCopy], older
     * than a minute. Android would remove them after a week; this does it at the next start. Returns how many.
     *
     * Moving to the trash sets no expiry date: MediaProvider chooses it and ignores one from apps, so
     * `date_expires` is never written ([trashDirect]).
     */
    @WorkerThread
    fun deleteStalePending(context: Context): Int = try {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val extras = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DATE_ADDED} < ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf((System.currentTimeMillis() / 1000 - 60).toString()))
        }
        var deleted = 0
        resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), extras, null)?.use { c ->
            while (c.moveToNext()) deleted += resolver.delete(ContentUris.withAppendedId(collection, c.getLong(0)), null, null)
        }
        deleted
    } catch (e: RuntimeException) {
        0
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
