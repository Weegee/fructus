// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheCleanerTest {
    private fun cache(): File = Files.createTempDirectory("cache").toFile().also { it.deleteOnExit() }

    private fun file(dir: File, path: String, age: Long): File =
        File(dir, path).apply { parentFile!!.mkdirs(); writeText("x"); setLastModified(System.currentTimeMillis() - age) }

    @Test
    fun clearsLeftoversOfAnExportThatDiedHalfway() {
        val c = cache()
        val a = file(c, "export/export.jpg", 10)
        val b = file(c, "export/export.jpg.q80", 10)
        val d = file(c, "export/before-replace", 10)
        assertEquals(3, CacheCleaner.clean(c))
        assertFalse(a.exists() || b.exists() || d.exists())
    }

    @Test
    fun keepsTheNewestFileOfEachFolder() {
        val c = cache()
        val oldShare = file(c, "share/a.jpg", 7_000)
        val oldClip = file(c, "clip/b.jpg", 5_000)
        val newClip = file(c, "clip/c.jpg", 3_000)
        // Shared after the copy: the clipboard image must still be there for a later paste.
        val newShare = file(c, "share/d.jpg", 1_000)
        assertEquals(2, CacheCleaner.clean(c))
        assertFalse(oldShare.exists())
        assertFalse(oldClip.exists())
        assertTrue(newClip.exists())
        assertTrue(newShare.exists())
    }

    @Test
    fun anEmptyOrMissingCacheIsFine() {
        assertEquals(0, CacheCleaner.clean(cache()))
    }
}
