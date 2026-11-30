// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TilingTest {
    @Test
    fun tilesCover12And50MpExactlyOnce() {
        for (size in listOf(PixelSize(4000, 3000), PixelSize(8160, 6120))) {
            val cover = ByteArray(size.width * size.height)
            for (t in tiles(size)) {
                assertTrue(t.width <= EXPORT_TILE && t.height <= EXPORT_TILE)
                for (y in t.top until t.bottom) for (x in t.left until t.right) cover[y * size.width + x]++
            }
            assertTrue(cover.all { it.toInt() == 1 })
        }
    }

    @Test
    fun aSmallImageIsOneTile() {
        assertEquals(listOf(PixelRect(0, 0, 640, 480)), tiles(PixelSize(640, 480)))
    }

    @Test
    fun previewKeepsTheAspectAndNeverScalesUp() {
        assertEquals(PixelSize(2048, 1536), previewSize(PixelSize(4000, 3000)))
        assertEquals(PixelSize(1536, 2048), previewSize(PixelSize(6120, 8160)))
        assertEquals(PixelSize(800, 600), previewSize(PixelSize(800, 600)))
    }
}
