// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

/**
 * Where saved copies go. Android lets an app put new images into any folder below Pictures and DCIM without a
 * permission; a folder elsewhere would need one, or a file picker for every copy.
 */
enum class CopyFolder(
    /** Stored in the settings, so it is stable. */
    val key: String,
    /** The path as the person reads it. */
    val path: String,
) {
    /** An album of its own. */
    FRUCTUS("fructus", "Pictures/Fructus"),

    /** Beside the photos the camera app takes. */
    CAMERA("camera", "DCIM/Camera"),
    ;

    /** The folder in the form MediaStore stores (`RELATIVE_PATH`). */
    val relativePath: String get() = "$path/"

    companion object {
        val DEFAULT = FRUCTUS

        /** The folder stored as [key]; anything unknown counts as not chosen. */
        fun ofKey(key: String?): CopyFolder = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
