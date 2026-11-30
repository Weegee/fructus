// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportNamesTest {
    @Test
    fun keepsTheBaseNameAndSwapsTheExtension() {
        assertEquals("PXL_20261130_141200.jpg", ExportNames.forExport("PXL_20261130_141200.jpg", "jpg"))
        assertEquals("IMG_0001.jpg", ExportNames.forExport("IMG_0001.HEIC", "jpg"))
        assertEquals("Screenshot_20261130.png", ExportNames.forExport("Screenshot_20261130.png", "png"))
        assertEquals("archive.tar.webp", ExportNames.forExport("archive.tar.gz", "webp"))
    }

    @Test
    fun cleansNamesFromOtherApps() {
        assertEquals("secret.jpg", ExportNames.forExport("../../data/secret.png", "jpg"))
        assertEquals("ab.jpg", ExportNames.forExport("a\u0000b:.jpg", "jpg"))
        assertEquals("hidden.jpg", ExportNames.forExport("..hidden.jpg", "jpg"))
        assertEquals("image.jpg", ExportNames.forExport("", "jpg"))
        assertEquals("image.jpg", ExportNames.forExport(".jpg", "jpg"))
        assertEquals("image.png", ExportNames.forExport("???.png", "png"))
        assertEquals("Ä Ö ü 日本.jpg", ExportNames.forExport("Ä Ö ü 日本.jpg", "jpg"))
        assertEquals(ExportNames.MAX_BASE_LENGTH, ExportNames.base("x".repeat(400) + ".jpg").length)
    }

    @Test
    fun mimeTypes() {
        assertEquals("image/jpeg", ExportNames.mimeOf("jpg"))
        assertEquals("image/png", ExportNames.mimeOf("PNG"))
        assertEquals("image/webp", ExportNames.mimeOf("webp"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun noMimeForHeic() {
        ExportNames.mimeOf("heic")
    }
}
