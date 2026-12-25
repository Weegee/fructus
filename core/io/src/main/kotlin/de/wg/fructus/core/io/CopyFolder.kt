// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

/** Where "Save as copy" puts the file. */
sealed interface CopyFolder {
    /** Stored in the settings, so it is stable: a word, or the tree address of a picked folder. */
    val key: String

    /** The folder as the person reads it. */
    val path: String

    /** A folder below Pictures or DCIM that MediaStore writes to without a permission. */
    sealed interface Media : CopyFolder {
        /** The folder in the form MediaStore stores (`RELATIVE_PATH`). */
        val relativePath: String get() = "$path/"
    }

    /** The default: an album of its own. */
    data object Fructus : Media {
        override val key = "fructus"
        override val path = "Pictures/Fructus"
    }

    /** Beside the camera photos. A choice of version 0.6; kept for phones where it is stored. */
    data object Camera : Media {
        override val key = "camera"
        override val path = "DCIM/Camera"
    }

    /** A folder from Android's folder picker, written through its provider. */
    data class Picked(val tree: String, override val path: String) : CopyFolder {
        override val key: String get() = tree
    }

    companion object {
        val DEFAULT: Media = Fructus

        /** The folder stored as [key], a picked one with its [name]; anything unknown counts as not chosen. */
        fun ofKey(key: String?, name: String? = null): CopyFolder = when {
            key == Camera.key -> Camera
            key != null && key.startsWith("content://") -> Picked(key, name ?: key.substringAfterLast('/'))
            else -> DEFAULT
        }
    }
}
