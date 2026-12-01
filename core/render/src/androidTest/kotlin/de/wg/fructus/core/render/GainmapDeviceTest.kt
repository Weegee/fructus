// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** T-HDR-1, geometry part: the gainmap moves exactly like the image (PLAN 6.10). */
@RunWith(AndroidJUnit4::class)
class GainmapDeviceTest {
    private fun contents(w: Int, h: Int, config: Bitmap.Config): Bitmap {
        val b = Bitmap.createBitmap(w, h, config)
        // Every pixel distinct in its alpha or colour, so a wrong mapping shows.
        val px = IntArray(w * h) { i -> Color.argb((i * 7) % 256, i % 256, (i / 256) % 256, (i * 13) % 256) }
        b.setPixels(px, 0, w, 0, 0, w, h)
        return b
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    @Test
    fun transformMatchesTheGeometryOfTheImage() {
        for (config in listOf(Bitmap.Config.ALPHA_8, Bitmap.Config.ARGB_8888)) {
            val src = contents(37, 23, config)
            val size = PixelSize(src.width, src.height)
            val srcPx = pixels(src)
            for (turns in 0..3) for (mirror in listOf(false, true)) for (crop in listOf(null, PixelRect(3, 2, 11, 7))) {
                val g = Geometry(turns, mirror, crop)
                val out = GainmapCarry.transform(src, g)
                val expectedSize = g.outputSize(size)
                assertEquals("$config $g", expectedSize, PixelSize(out.width, out.height))
                assertEquals("$config $g", config, out.config)
                val expected = IntArray(expectedSize.width * expectedSize.height) { i ->
                    val t = g.sourceTexel(size, i % expectedSize.width, i / expectedSize.width)
                    srcPx[t.y * size.width + t.x]
                }
                assertArrayEquals("$config $g", expected, pixels(out))
            }
        }
    }

    @Test
    fun carryKeepsTheMetadataAndScalesTheCrop() {
        val gainmap = Gainmap(contents(100, 75, Bitmap.Config.ALPHA_8)).apply {
            setRatioMax(4f, 4f, 4f)
            setRatioMin(1f, 1f, 1f)
            setGamma(1f, 1f, 1f)
            setDisplayRatioForFullHdr(4f)
            setMinDisplayRatioForHdrTransition(1.5f)
        }
        val params = RenderParams(PointSliders(exposure = 50), geometry = Geometry(1, crop = PixelRect(0, 0, 150, 200)))
        val carried = GainmapCarry.carry(gainmap, PixelSize(400, 300), params)
        assertEquals(PixelSize(38, 50), PixelSize(carried.gainmapContents.width, carried.gainmapContents.height))
        assertArrayEquals(floatArrayOf(4f, 4f, 4f), carried.ratioMax, 0f)
        assertEquals(4f, carried.displayRatioForFullHdr, 0f)
        assertEquals(1.5f, carried.minDisplayRatioForHdrTransition, 0f)
    }

    @Test
    fun straightenedTransformKeepsConfigSizeAndAFlatMap() { // T-HDR-1
        for (config in listOf(Bitmap.Config.ALPHA_8, Bitmap.Config.ARGB_8888)) {
            val flat = Bitmap.createBitmap(40, 30, config)
            flat.setPixels(IntArray(40 * 30) { Color.argb(255, 90, 90, 90) }, 0, 40, 0, 0, 40, 30)
            val g = Geometry(1, true, PixelRect(-1, 2, 31, 38), 12.0)
            val out = GainmapCarry.transform(flat, g)
            assertEquals(config, out.config)
            assertEquals(PixelSize(31, 38), PixelSize(out.width, out.height))
            val before = pixels(flat)[0]
            assertTrue(pixels(out).all { it == before })
        }
    }

    @Test
    fun aQuarterTurnByAngleEqualsTheExactTransform() {
        for (config in listOf(Bitmap.Config.ALPHA_8, Bitmap.Config.ARGB_8888)) {
            val src = contents(23, 23, config)
            assertArrayEquals("$config", pixels(GainmapCarry.transform(src, Geometry(1))), pixels(GainmapCarry.transform(src, Geometry(0, false, null, 90.0))))
        }
    }

    @Test
    fun carryWithAStraightenedCropKeepsMetadataAndSizesTheGainmap() { // T-HDR-1
        val gainmap = Gainmap(contents(100, 75, Bitmap.Config.ALPHA_8)).apply {
            setRatioMax(4f, 4f, 4f)
            setDisplayRatioForFullHdr(4f)
        }
        val params = RenderParams(geometry = Geometry(0, false, PixelRect(20, 10, 300, 200), 5.0))
        val carried = GainmapCarry.carry(gainmap, PixelSize(400, 300), params)
        // The crop in gainmap pixels: 5 .. 80 and 2 .. 53, widened to whole pixels.
        assertEquals(PixelSize(75, 51), PixelSize(carried.gainmapContents.width, carried.gainmapContents.height))
        assertArrayEquals(floatArrayOf(4f, 4f, 4f), carried.ratioMax, 0f)
        assertEquals(4f, carried.displayRatioForFullHdr, 0f)
    }
}
