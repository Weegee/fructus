// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GainmapGeometryTest {
    private val image = PixelSize(4000, 3000)
    private val gainmap = PixelSize(1000, 750) // quarter resolution, as on Pixel cameras

    @Test
    fun withoutCropTheGeometryStays() {
        for (turns in 0..3) {
            val g = Geometry(turns, mirror = turns % 2 == 0)
            assertSame(g, g.forGainmap(image, gainmap))
        }
    }

    @Test
    fun cropIsScaledToGainmapPixels() {
        val g = Geometry(crop = PixelRect(400, 300, 2000, 1500)).forGainmap(image, gainmap)
        assertEquals(PixelRect(100, 75, 500, 375), g.crop)
    }

    @Test
    fun cropIsWidenedToWholeGainmapPixels() {
        val g = Geometry(crop = PixelRect(401, 302, 1999, 1497)).forGainmap(image, gainmap)
        // 401/4 = 100.25 → 100; (401+1999)/4 = 600 → 600; 302/4 = 75.5 → 75; 1799/4 = 449.75 → 450
        assertEquals(PixelRect(100, 75, 500, 375), g.crop)
    }

    @Test
    fun cropIsScaledInTheUprightFrameAfterQuarterTurns() {
        // After one turn the upright image is 3000 x 4000 and the upright gainmap 750 x 1000.
        val g = Geometry(1, mirror = true, crop = PixelRect(0, 2000, 3000, 2000)).forGainmap(image, gainmap)
        assertEquals(PixelRect(0, 500, 750, 500), g.crop)
        assertEquals(1, g.quarterTurns)
        assertTrue(g.mirror)
    }

    @Test
    fun tinyCropKeepsAtLeastOneGainmapPixel() {
        val g = Geometry(crop = PixelRect(3999, 2999, 1, 1)).forGainmap(image, gainmap)
        assertEquals(PixelRect(999, 749, 1, 1), g.crop)
    }

    @Test
    fun gainmapCropCoversTheImageCropForEveryGeometry() { // T-HDR-1, size part
        val odd = PixelSize(1001, 751) // gainmap sizes need not divide the image size
        for (turns in 0..3) for (mirror in listOf(false, true)) {
            val upright = Geometry(turns).uprightSize(image)
            val crop = PixelRect(upright.width / 7, upright.height / 5, upright.width / 2, upright.height / 3)
            val g = Geometry(turns, mirror, crop).forGainmap(image, odd)
            val gc = g.crop!!
            val ug = Geometry(turns).uprightSize(odd)
            val fx = ug.width.toDouble() / upright.width
            val fy = ug.height.toDouble() / upright.height
            assertTrue(gc.left <= crop.left * fx && gc.right >= crop.right * fx)
            assertTrue(gc.top <= crop.top * fy && gc.bottom >= crop.bottom * fy)
            // At most one gainmap pixel wider on each side.
            assertTrue(gc.width <= crop.width * fx + 2 && gc.height <= crop.height * fy + 2)
            g.outputSize(odd) // inside the upright gainmap, else this throws
        }
    }
}
