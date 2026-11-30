// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

/** File names and folders of exports. */
object ExportNames {
    /** MediaStore folder of saved copies (PLAN 8.3). */
    const val COPY_FOLDER = "Pictures/Fructus/"

    /** Longest base name kept; providers differ, 255 bytes is the usual file system limit. */
    const val MAX_BASE_LENGTH = 100

    /** Used when the source gave no usable name. */
    const val FALLBACK_BASE = "image"

    /**
     * Name of an export of [sourceName] with [extension]: the source's base name, cleaned, plus
     * the export extension. MediaStore appends " (1)" itself when the name is taken.
     */
    fun forExport(sourceName: String, extension: String): String = "${base(sourceName)}.$extension"

    /** [sourceName] without extension and path, with characters that file systems refuse removed. */
    fun base(sourceName: String): String {
        val leaf = sourceName.substringAfterLast('/').substringAfterLast('\\')
        val dot = leaf.lastIndexOf('.')
        val stem = if (dot >= 0) leaf.substring(0, dot) else leaf
        val clean = stem
            .filterNot { it.isISOControl() || it in "\\/:*?\"<>|" }
            .trim()
            .trimStart('.')
        val cut = if (clean.length > MAX_BASE_LENGTH) clean.take(MAX_BASE_LENGTH).trimEnd() else clean
        return cut.ifEmpty { FALLBACK_BASE }
    }

    /** MIME type of an export extension; the share sheet and the clipboard need it. */
    fun mimeOf(extension: String): String = when (extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> throw IllegalArgumentException("not an export extension: $extension")
    }
}
