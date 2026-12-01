// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import java.io.File

/**
 * What Fructus leaves in the cache, and what it clears at the next start (PLAN 7, T-PRIV-1): files of an
 * export that a dead process left, and old shares and clipboard images. Nothing here touches the session
 * folder; [de.wg.fructus.core.edit.DraftStore] owns that.
 */
object CacheCleaner {
    /** Cache folders, shared with `res/xml/file_paths.xml` and `Targets`. */
    const val EXPORT = "export"
    const val SHARE = "share"
    const val CLIP = "clip"

    /**
     * Deletes everything in [cacheDir]/export, and from the share and clipboard folders all files except the
     * newest one of each folder (the clipboard image is read when someone pastes, which can be much later).
     * Returns the number of files deleted.
     */
    fun clean(cacheDir: File): Int {
        var deleted = 0
        File(cacheDir, EXPORT).walkBottomUp().filter { it.isFile }.forEach { if (it.delete()) deleted++ }
        for (name in listOf(SHARE, CLIP)) {
            val files = File(cacheDir, name).listFiles()?.filter(File::isFile).orEmpty()
            val newest = files.maxByOrNull { it.lastModified() }
            for (file in files) if (file !== newest && file.delete()) deleted++
        }
        return deleted
    }
}
