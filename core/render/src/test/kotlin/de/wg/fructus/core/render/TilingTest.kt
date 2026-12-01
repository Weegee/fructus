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

    @Test
    fun theMarginAreaHoldsTheTileAndStaysInTheImage() {
        val full = PixelSize(8160, 6120)
        for (margin in listOf(0, 7, 25, 64 + 25)) for (t in tiles(full)) {
            val a = withMargin(t, full, margin)
            assertTrue(a.left <= t.left && a.top <= t.top && a.right >= t.right && a.bottom >= t.bottom)
            assertTrue(a.left >= 0 && a.top >= 0 && a.right <= full.width && a.bottom <= full.height)
            // the full margin on every side, except where the image ends
            assertEquals(if (t.left == 0) 0 else margin, t.left - a.left)
            assertEquals(if (t.top == 0) 0 else margin, t.top - a.top)
            assertEquals(if (t.right == full.width) 0 else margin, a.right - t.right)
            assertEquals(if (t.bottom == full.height) 0 else margin, a.bottom - t.bottom)
        }
        assertEquals(PixelRect(0, 0, 64, 48), withMargin(PixelRect(0, 0, 64, 48), PixelSize(64, 48), 10))
        assertEquals(PixelRect(10, 20, 30, 40), withMargin(PixelRect(10, 20, 30, 40), PixelSize(100, 100), 0))
    }
}
