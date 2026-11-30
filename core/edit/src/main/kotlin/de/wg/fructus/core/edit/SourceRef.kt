// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/** Which kind of content provider an incoming image URI belongs to (PLAN 8.1, 8.3). */
enum class SourceKind(val key: String) {
    /** A MediaStore item: galleries, screenshot preview. Replacing works with a system prompt. */
    MEDIA_STORE("media"),

    /** The Android photo picker: read only, never writable. */
    PICKER("picker"),

    /** A document of the storage access framework, possibly with a persisted grant. */
    DOCUMENT("document"),

    /** Any other provider, for example the FileProvider of a sending app. */
    OTHER("other");

    companion object {
        fun ofKey(key: String?): SourceKind = entries.firstOrNull { it.key == key } ?: OTHER
    }
}

/**
 * Where the image of a draft came from, so that "Replace original" and "Delete screenshot" still
 * know their target after the process ended. Grants are not stored: a temporary grant ends with
 * the process (10.4-5), so callers check the live grant instead.
 */
data class SourceRef(
    /** The content URI as the sender gave it. */
    val uri: String,
    val kind: SourceKind,
    /** A screenshot in a MediaStore screenshot folder: the export sheet offers copy and delete. */
    val screenshot: Boolean = false,
    /** Fructus took a persistable grant for [uri] (storage access framework). */
    val persisted: Boolean = false,
)
