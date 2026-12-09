// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.WorkerThread
import de.wg.fructus.core.edit.SourceKind
import de.wg.fructus.core.edit.SourceRef
import de.wg.fructus.core.io.Incoming
import de.wg.fructus.core.io.IncomingIntent
import de.wg.fructus.core.io.ReplaceTarget
import de.wg.fructus.core.io.SourceKinds
import de.wg.fructus.core.io.SourceState
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The source as Fructus found it when the image arrived. */
data class SourceInfo(val ref: SourceRef, val displayName: String, val mimeType: String)

/** Android side of core/io: intents, grants and the source URI. */
object SourceAccess {
    private const val TAG = "Fructus"

    /** Authority of the app's own FileProvider (manifest), for shares and the clipboard. */
    fun ownAuthority(context: Context): String = context.packageName + ".files"

    /** The image of [intent], or null when it carries none Fructus accepts. */
    fun incoming(context: Context, intent: Intent): Incoming? {
        val clip = intent.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri?.toString() } }.orEmpty()
        val stream = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.toString()
        return IncomingIntent.parse(
            intent.action, intent.type, intent.dataString, stream, clip, intent.flags, ownAuthority(context),
        )
    }

    /**
     * Name, kind and screenshot flag of [uri]. [persisted] says whether Fructus took a
     * persistable grant for it. Reading what the provider will not tell is not an error.
     */
    @WorkerThread
    fun describe(context: Context, uri: Uri, persisted: Boolean): SourceInfo {
        val resolver = context.contentResolver
        val kind = SourceKinds.of(uri.toString(), DocumentsContract.isDocumentUri(context, uri))
        val name = column(resolver, uri, OpenableColumns.DISPLAY_NAME) ?: uri.lastPathSegment ?: ""
        val relativePath = if (kind == SourceKind.MEDIA_STORE) column(resolver, uri, MediaStore.MediaColumns.RELATIVE_PATH) else null
        val screenshot = SourceKinds.isScreenshot(kind, relativePath, name)
        val mime = runCatching { resolver.getType(uri) }.getOrNull() ?: ""
        return SourceInfo(SourceRef(uri.toString(), kind, screenshot, persisted), name, mime)
    }

    /**
     * Takes a persistable grant when the sender offered one (storage access framework), with
     * write access if it was given. Returns whether a grant was taken.
     */
    fun persist(context: Context, uri: Uri, write: Boolean): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        return try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
            true
        } catch (e: SecurityException) {
            if (!write) return false
            // The provider offered reading only.
            persist(context, uri, write = false)
        }
    }

    /** Releases a persisted grant of an earlier session; Android keeps only a limited number. */
    fun release(context: Context, ref: SourceRef?) {
        if (ref == null || !ref.persisted) return
        val uri = Uri.parse(ref.uri)
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.releasePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    /**
     * The URI that is written when the original is replaced: the MediaStore item behind a photo picker photo
     * (the picker URI itself is read only), else the source URI. Null for a cloud photo from the picker.
     */
    fun writeTarget(ref: SourceRef): Uri? {
        if (ref.kind != SourceKind.PICKER) return Uri.parse(ref.uri)
        val id = SourceKinds.localPickerMediaId(ref.uri) ?: return null
        return ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id)
    }

    /** What the export sheet needs to decide on "Replace original" and the trash, right now. */
    @WorkerThread
    fun state(context: Context, ref: SourceRef, sameFormat: Boolean, locationHidden: Boolean): SourceState {
        val uri = Uri.parse(ref.uri)
        return SourceState(
            kind = ref.kind,
            writeGrant = hasGrant(context, writeTarget(ref) ?: uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
            persisted = ref.persisted,
            exists = exists(context.contentResolver, uri),
            sameFormat = sameFormat,
            screenshot = ref.screenshot,
            locationHidden = locationHidden,
            pickerLocal = ref.kind == SourceKind.PICKER && SourceKinds.localPickerMediaId(ref.uri) != null,
        )
    }

    fun hasGrant(context: Context, uri: Uri, flag: Int): Boolean =
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED

    /** True or false when the provider answers, null when Fructus may not ask (no grant). */
    @WorkerThread
    private fun exists(resolver: ContentResolver, uri: Uri): Boolean? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } ?: false
    } catch (e: SecurityException) {
        null
    } catch (e: RuntimeException) {
        // Document providers throw IllegalArgumentException and others for deleted files.
        Log.i(TAG, "source query failed: ${e.javaClass.simpleName}")
        false
    }

    private fun column(resolver: ContentResolver, uri: Uri, name: String): String? = try {
        resolver.query(uri, arrayOf(name), null, null, null)?.use { c ->
            val i = c.getColumnIndex(name)
            if (c.moveToFirst() && i >= 0 && !c.isNull(i)) c.getString(i) else null
        }
    } catch (e: RuntimeException) {
        null
    }

    /** The source URI for [de.wg.fructus.core.io.SafeReplace]. */
    class Target(private val resolver: ContentResolver, private val uri: Uri) : ReplaceTarget {
        override fun openTruncating(): OutputStream =
            resolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream for the source")

        override fun openRead(): InputStream =
            resolver.openInputStream(uri) ?: throw IOException("no input stream for the source")
    }
}
