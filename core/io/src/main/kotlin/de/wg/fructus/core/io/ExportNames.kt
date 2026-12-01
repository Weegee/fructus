// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

/** File names and folders of exports. */
object ExportNames {
    /** MediaStore folder of saved copies (PLAN 8.3). */
    const val COPY_FOLDER = "Pictures/Fructus/"

    /** Longest base name kept; providers differ, 255 bytes is the usual file system limit. */
    const val MAX_BASE_LENGTH = 100

    /** Longest base name in UTF-8 bytes: 255 is the usual limit, the rest is room for " (1)" and the extension. */
    const val MAX_BASE_BYTES = 200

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
        val cut = cut(clean, MAX_BASE_LENGTH, MAX_BASE_BYTES).trimEnd()
        return cut.ifEmpty { FALLBACK_BASE }
    }

    /** The start of [text] with at most [maxChars] chars and [maxBytes] UTF-8 bytes, cut between code points. */
    private fun cut(text: String, maxChars: Int, maxBytes: Int): String {
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val n = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            val chars = Character.charCount(cp)
            if (bytes + n > maxBytes || i + chars > maxChars) break
            bytes += n
            i += chars
        }
        return text.substring(0, i)
    }

    /** MIME type of an export extension; the share sheet and the clipboard need it. */
    fun mimeOf(extension: String): String = when (extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> throw IllegalArgumentException("not an export extension: $extension")
    }
}
