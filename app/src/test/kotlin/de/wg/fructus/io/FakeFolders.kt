// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.provider.MediaStore
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/**
 * A documents app with folders in [base], for the folder the person picks. A document id is the path below [base].
 * It gives a taken name a number, as Android's provider for the phone's storage does.
 */
class FakeDocuments : DocumentsProvider() {
    /** Writing into a new document fails, as on a full or vanished card. */
    var broken = false
    val types = mutableMapOf<String, String>()

    private val base: File get() = File(context!!.filesDir, "documents")

    private fun file(id: String): File = File(base, id).also { if (!it.exists()) throw FileNotFoundException(id) }

    fun folder(id: String): File = File(base, id).apply { mkdirs() }

    fun tree(id: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, id)

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf())

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val file = file(documentId)
        val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
        return MatrixCursor(columns).apply {
            addRow(columns.map { column ->
                when (column) {
                    Document.COLUMN_DOCUMENT_ID -> documentId
                    Document.COLUMN_DISPLAY_NAME -> "Folder " + file.name
                    Document.COLUMN_MIME_TYPE -> if (file.isDirectory) Document.MIME_TYPE_DIR else types[documentId]
                    Document.COLUMN_FLAGS -> if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_DELETE
                    else -> null
                }
            })
        }
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(arrayOf())

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = documentId.startsWith("$parentDocumentId/")

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = file(parentDocumentId)
        var name = displayName
        var number = 0
        while (File(parent, name).exists()) {
            number++
            name = displayName.substringBeforeLast('.') + " ($number)." + displayName.substringAfterLast('.')
        }
        File(parent, name).createNewFile()
        return "$parentDocumentId/$name".also { types[it] = mimeType }
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(documentId), if (broken) ParcelFileDescriptor.MODE_READ_ONLY else ParcelFileDescriptor.parseMode(mode))

    override fun deleteDocument(documentId: String) {
        file(documentId).delete()
    }

    companion object {
        const val AUTHORITY = "de.wg.fructus.test.documents"

        fun register(): FakeDocuments = Robolectric.buildContentProvider(FakeDocuments::class.java).create(
            ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.MANAGE_DOCUMENTS
                writePermission = Manifest.permission.MANAGE_DOCUMENTS
            },
        ).get()
    }
}

/** Enough of MediaStore for a copy to Pictures/Fructus: it remembers each new image and its bytes. */
class FakeMedia : ContentProvider() {
    val images = mutableListOf<ContentValues>()

    fun bytes(index: Int): ByteArray = File(context!!.filesDir, "media-$index").readBytes()

    override fun onCreate(): Boolean = true

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        images += ContentValues(values)
        return Uri.withAppendedPath(uri, (images.size - 1).toString())
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(
        File(context!!.filesDir, "media-" + uri.lastPathSegment), ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE,
    )

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 1

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 1

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    companion object {
        fun register(): FakeMedia = Robolectric.buildContentProvider(FakeMedia::class.java).create(MediaStore.AUTHORITY).get()
    }
}
