// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import de.wg.fructus.core.edit.SourceKind

/** How an image reached Fructus (PLAN 8.1). */
enum class Via { VIEW, EDIT, SEND, PICKER, DOCUMENT }

/** An image URI handed to Fructus and the grants that came with it. */
data class Incoming(
    val uri: String,
    val via: Via,
    val read: Boolean,
    val write: Boolean,
    /** The sender allows making the grant persistent (photo picker, storage access framework). */
    val persistable: Boolean,
)

/**
 * Reads an image intent from its plain parts, so that the rules run as JVM tests. The activity
 * passes `Intent.getAction()`, `getType()`, `getDataString()`, `EXTRA_STREAM`, the URIs in
 * `ClipData` and `getFlags()`.
 */
object IncomingIntent {
    const val ACTION_VIEW = "android.intent.action.VIEW"
    const val ACTION_EDIT = "android.intent.action.EDIT"
    const val ACTION_SEND = "android.intent.action.SEND"

    /** Values of `Intent.FLAG_GRANT_*`; core/io stays free of Android classes. */
    const val FLAG_READ = 0x1
    const val FLAG_WRITE = 0x2
    const val FLAG_PERSISTABLE = 0x40

    /**
     * The image of an intent, or null when it carries none Fructus accepts: other actions, a
     * non-image type, no URI, a scheme other than `content`, or a URI of [ownAuthority] (the
     * app's own FileProvider; a sender must not make Fructus re-export its private files).
     */
    fun parse(
        action: String?,
        type: String?,
        data: String?,
        stream: String?,
        clip: List<String>,
        flags: Int,
        ownAuthority: String,
    ): Incoming? {
        val via = when (action) {
            ACTION_VIEW -> Via.VIEW
            ACTION_EDIT -> Via.EDIT
            ACTION_SEND -> Via.SEND
            else -> return null
        }
        if (type != null && !type.startsWith("image/", ignoreCase = true)) return null
        // SEND carries the image in EXTRA_STREAM and ClipData; VIEW and EDIT in the data URI.
        val uri = if (via == Via.SEND) stream ?: clip.firstOrNull() else data ?: clip.firstOrNull()
        uri ?: return null
        if (!isAccepted(uri, ownAuthority)) return null
        return Incoming(
            uri = uri,
            via = via,
            read = flags and FLAG_READ != 0,
            write = flags and FLAG_WRITE != 0,
            persistable = flags and FLAG_PERSISTABLE != 0,
        )
    }

    /** Whether [uri] is a `content` URI of another app. */
    fun isAccepted(uri: String, ownAuthority: String): Boolean {
        val authority = authorityOf(uri) ?: return false
        return authority.isNotEmpty() && authority != ownAuthority
    }

    /** The authority of a `content://` URI, or null for any other scheme. */
    fun authorityOf(uri: String): String? {
        val prefix = "content://"
        if (!uri.startsWith(prefix, ignoreCase = true)) return null
        val rest = uri.substring(prefix.length)
        val end = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
        // User info and port have no place in a content URI; refuse rather than guess.
        val authority = rest.substring(0, end)
        // Android decodes percent escapes in the authority; a plain authority has none, so refuse rather than decode.
        return if ('@' in authority || ':' in authority || '%' in authority) null else authority
    }

    /** The path of a `content://` URI without query and fragment, or "" when it has none. */
    fun pathOf(uri: String): String {
        val rest = uri.substringAfter("://", "")
        val slash = rest.indexOf('/')
        if (slash < 0) return ""
        return rest.substring(slash).substringBefore('?').substringBefore('#')
    }
}

/** Sorts a source URI into a [SourceKind] (PLAN 8.2, 8.3). */
object SourceKinds {
    /** Authority of MediaStore; the photo picker also uses it, under `/picker`. */
    const val MEDIA_AUTHORITY = "media"

    /** Authority the photo picker used before Android 14 for some URIs. */
    const val PICKER_AUTHORITY = "com.android.providers.media.photopicker"

    /**
     * [isDocument] is `DocumentsContract.isDocumentUri`, which the caller knows and core/io cannot
     * compute without Android.
     */
    fun of(uri: String, isDocument: Boolean): SourceKind {
        val authority = IncomingIntent.authorityOf(uri) ?: return SourceKind.OTHER
        val path = IncomingIntent.pathOf(uri)
        return when {
            authority == PICKER_AUTHORITY -> SourceKind.PICKER
            // Covers /picker/... and /picker_get_content/...
            authority == MEDIA_AUTHORITY && path.startsWith("/picker") -> SourceKind.PICKER
            isDocument -> SourceKind.DOCUMENT
            authority == MEDIA_AUTHORITY -> SourceKind.MEDIA_STORE
            else -> SourceKind.OTHER
        }
    }

    /** Provider of the photos that are on the device; cloud providers have their own authority. */
    const val LOCAL_PICKER_PROVIDER = "com.android.providers.media.photopicker"

    /**
     * The MediaStore id behind the photo picker URI of a photo that is on the device, or null for any other URI
     * and for cloud photos (they have no MediaStore id). Verified on the test phone 2026-12-09 (probe P16):
     * `content://media/picker/0/com.android.providers.media.photopicker/media/150388` is
     * `content://media/external/images/media/150388`.
     */
    fun localPickerMediaId(uri: String): Long? {
        val authority = IncomingIntent.authorityOf(uri) ?: return null
        val segments = IncomingIntent.pathOf(uri).split('/').filter { it.isNotEmpty() }
        val id = segments.lastOrNull()?.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toLongOrNull() ?: return null
        if (segments.size < 2 || segments[segments.size - 2] != "media") return null
        val ok = when (authority) {
            // /picker/<user>/<provider>/media/<id> and /picker_get_content/<user>/<provider>/media/<id>
            MEDIA_AUTHORITY -> segments.size == 5 && segments[0].startsWith("picker") && segments[2] == LOCAL_PICKER_PROVIDER
            PICKER_AUTHORITY -> segments.size == 2
            else -> false
        }
        return if (ok) id else null
    }

    /**
     * Whether a source is a screenshot: a MediaStore item in a `Screenshots` folder under
     * `Pictures/` or `DCIM/`. Only MediaStore items count, because only they can go to the trash.
     * Without [relativePath] the system's file name pattern `Screenshot_` decides.
     */
    fun isScreenshot(kind: SourceKind, relativePath: String?, displayName: String?): Boolean {
        if (kind != SourceKind.MEDIA_STORE) return false
        if (relativePath != null) {
            val p = relativePath.trimEnd('/').lowercase()
            return p == "pictures/screenshots" || p == "dcim/screenshots"
        }
        return displayName?.startsWith("Screenshot_") == true
    }
}
