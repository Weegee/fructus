// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import de.wg.fructus.Debug
import de.wg.fructus.core.io.CopyFolder
import java.io.File
import java.io.IOException

/**
 * A folder from Android's folder picker as the place for copies. The picker's grant covers this folder and what is
 * in it, and needs no permission.
 */
object PickedFolders {
    private const val TAG = "Fructus"

    /** Android's provider for the phone's storage and SD cards. */
    private const val STORAGE = "com.android.externalstorage.documents"

    /** Where the folder picker opens: at the folder in use. A folder that does not exist yet is ignored. */
    fun startAt(folder: CopyFolder): Uri = when (folder) {
        is CopyFolder.Media -> DocumentsContract.buildDocumentUri(STORAGE, "primary:" + folder.path)
        is CopyFolder.Picked -> parentOf(Uri.parse(folder.tree))
    }

    /**
     * Keeps the access to [tree] that the picker granted and names the folder. Pictures/Fructus is the default,
     * which needs no grant. A grant Android does not keep leaves the folder unavailable, which the settings show.
     */
    @WorkerThread
    fun adopt(context: Context, tree: Uri): CopyFolder {
        val id = DocumentsContract.getTreeDocumentId(tree)
        if (tree.authority == STORAGE && id == "primary:" + CopyFolder.Fructus.path) return CopyFolder.Fructus
        try {
            context.contentResolver.takePersistableUriPermission(tree, ACCESS)
        } catch (e: SecurityException) {
            Log.w(TAG, "the folder grant cannot be kept")
            Debug.log.warn("settings", "folder.grant_not_kept")
        }
        return CopyFolder.Picked(tree.toString(), nameOf(context, tree, id))
    }

    /** Lets go of the access to a folder that is no longer used. */
    fun release(context: Context, folder: CopyFolder.Picked) {
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(folder.tree), ACCESS)
        } catch (e: SecurityException) {
            // Already revoked: there is nothing to let go of.
        }
    }

    /** The access is still granted, and the folder is still there and takes new files. */
    @WorkerThread
    fun available(context: Context, folder: CopyFolder.Picked): Boolean {
        val tree = Uri.parse(folder.tree)
        val resolver = context.contentResolver
        if (resolver.persistedUriPermissions.none { it.uri == tree && it.isWritePermission }) return false
        return try {
            resolver.query(parentOf(tree), arrayOf(Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS), null, null)?.use {
                it.moveToFirst() && it.getString(0) == Document.MIME_TYPE_DIR && it.getInt(1) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true
        } catch (e: Exception) {
            // Providers throw what they like for a folder that is gone.
            false
        }
    }

    /**
     * Writes [file] as a new document in [folder] and returns its address. The provider gives a taken name a
     * number. Nothing half written stays: a failure deletes the document, and so does the next start when the
     * process died while writing ([deleteUnfinished]). Throws when the folder does not take the file.
     */
    @WorkerThread
    fun write(context: Context, folder: CopyFolder.Picked, file: File, name: String, mimeType: String): Uri {
        if (!available(context, folder)) throw IOException("the folder is not available")
        val resolver = context.contentResolver
        val target = DocumentsContract.createDocument(resolver, parentOf(Uri.parse(folder.tree)), mimeType, name)
            ?: throw IOException("the folder refused a new file")
        remember(context) { it + target.toString() }
        try {
            resolver.openOutputStream(target, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("no output stream for the new file")
        } catch (e: Throwable) {
            if (delete(resolver, target)) remember(context) { it - target.toString() }
            throw e
        }
        remember(context) { it - target.toString() }
        return target
    }

    /** Deletes files that [write] began and never finished. */
    @WorkerThread
    fun deleteUnfinished(context: Context) {
        val open = unfinished(context)
        if (open.isEmpty()) return
        open.forEach { delete(context.contentResolver, Uri.parse(it)) }
        // One try: what cannot be deleted now is in a folder that is gone or no longer granted.
        remember(context) { emptySet() }
    }

    private fun delete(resolver: ContentResolver, document: Uri): Boolean = try {
        DocumentsContract.deleteDocument(resolver, document)
    } catch (e: Exception) {
        false
    }

    private fun parentOf(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /** "Pictures/Trips" for a folder of the phone, with the card's name in front on a card; else what its app calls it. */
    private fun nameOf(context: Context, tree: Uri, id: String): String {
        if (tree.authority == STORAGE) {
            val volume = id.substringBefore(':')
            val below = id.substringAfter(':', "")
            val root = when (volume) {
                "primary" -> null
                "home" -> "Documents"
                else -> context.getSystemService(StorageManager::class.java).storageVolumes
                    .firstOrNull { it.uuid == volume }?.getDescription(context) ?: volume
            }
            val name = listOfNotNull(root, below.ifEmpty { null }).joinToString("/")
            if (name.isNotEmpty()) return name
        }
        val named = try {
            context.contentResolver.query(parentOf(tree), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
        return named?.ifEmpty { null } ?: id
    }

    private fun prefs(context: Context) = context.getSharedPreferences("unfinished", Context.MODE_PRIVATE)

    private fun unfinished(context: Context): Set<String> = prefs(context).getStringSet(DOCUMENTS, null).orEmpty()

    /** Written at once, so that it is there when the process dies in the middle of a file. */
    private fun remember(context: Context, change: (Set<String>) -> Set<String>) {
        val next = change(unfinished(context))
        prefs(context).edit(commit = true) { putStringSet(DOCUMENTS, next) }
    }

    private const val DOCUMENTS = "documents"
    private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
}
