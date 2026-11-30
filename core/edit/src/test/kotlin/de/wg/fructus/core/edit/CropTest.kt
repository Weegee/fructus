// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt
import kotlin.random.Random

class CropTest {
    private val photo = ImageSize(4000, 3000)

    @Test
    fun defaultCropIsTheWholeImage() {
        val c = Crop()
        assertTrue(c.isDefault)
        assertTrue(c.fits(photo))
        assertEquals(CropPixels(0, 0, 4000, 3000), c.pixels(photo))
        assertEquals(ImageSize(3000, 4000), c.rotatedLeft().upright(photo))
    }

    /** Where a point of the source lands in the upright image: clockwise turns, then the mirror. */
    private fun upright(c: Crop, src: ImageSize, x: Double, y: Double): Pair<Double, Double> {
        var px = x
        var py = y
        var w = src.width.toDouble()
        var h = src.height.toDouble()
        repeat(c.quarterTurns) {
            val nx = h - py
            py = px
            px = nx
            w = h.also { h = w }
        }
        if (c.mirror) px = w - px
        return px to py
    }

    @Test
    fun rotateLeftTurnsTheVisiblePictureCounterclockwise() {
        val src = ImageSize(40, 30)
        for (turns in 0..3) for (mirror in listOf(false, true)) {
            val c = Crop(quarterTurns = turns, mirror = mirror)
            val w = c.upright(src).width.toDouble()
            val r = c.rotatedLeft()
            for ((x, y) in listOf(3.0 to 5.0, 39.0 to 1.0, 20.0 to 29.0)) {
                val (ux, uy) = upright(c, src, x, y)
                // counterclockwise on screen: (x, y) goes to (y, W - x)
                assertEquals("turns $turns mirror $mirror", uy to w - ux, upright(r, src, x, y))
            }
        }
    }

    @Test
    fun mirrorFlipsTheVisiblePicture() {
        val src = ImageSize(40, 30)
        for (turns in 0..3) for (mirror in listOf(false, true)) {
            val c = Crop(quarterTurns = turns, mirror = mirror, angleTenths = 37, centerX = 100_000)
            val w = c.upright(src).width.toDouble()
            val (ux, uy) = upright(c, src, 3.0, 5.0)
            val m = c.mirrored()
            assertEquals(w - ux to uy, upright(m, src, 3.0, 5.0))
            assertEquals(-37, m.angleTenths)
            assertEquals(-100_000, m.centerX)
            assertEquals(c, m.mirrored())
        }
    }

    @Test
    fun fourLeftTurnsAreNoTurn() {
        val c = Crop(mirror = true, angleTenths = -12, aspect = AspectRatio.R3_2, landscape = false,
            centerX = 10_000, centerY = -20_000, width = 500_000, height = 400_000)
        assertEquals(c, c.rotatedLeft().rotatedLeft().rotatedLeft().rotatedLeft())
        val once = c.rotatedLeft()
        assertEquals(true, once.landscape)
        assertEquals(-20_000, once.centerX)
        assertEquals(-10_000, once.centerY)
        assertEquals(400_000, once.width)
    }

    @Test
    fun squareTurnedBy45DegreesKeepsTheInscribedSquare() {
        val sq = ImageSize(1000, 1000)
        val c = Crop().withAngle(450, sq)
        val r = c.rect(sq)
        val side = 1000 / sqrt(2.0)
        assertEquals(side, r.width, 0.01)
        assertEquals(side, r.height, 0.01)
        assertTrue(c.fits(sq))
    }

    @Test
    fun straighteningBackRestoresTheCrop() {
        val start = Crop().withAspect(AspectRatio.R16_9, null, photo)
        val tilted = start.withAngle(-35, photo)
        assertTrue(tilted.fits(photo))
        assertTrue(tilted.width < start.width)
        assertEquals(start.width.toDouble() / start.height, tilted.width.toDouble() / tilted.height, 1e-4)
        assertEquals(start, start.withAngle(0, photo))
    }

    @Test
    fun aspectsGiveTheLargestCentredFrame() {
        assertEquals(CropPixels(500, 0, 3000, 3000), Crop().withAspect(AspectRatio.SQUARE, null, photo).pixels(photo))
        assertEquals(CropPixels(0, 375, 4000, 2250), Crop().withAspect(AspectRatio.R16_9, null, photo).pixels(photo))
        val portrait = Crop().withAspect(AspectRatio.ORIGINAL, false, photo).pixels(photo)
        assertEquals(CropPixels(875, 0, 2250, 3000), portrait)
        assertEquals(CropPixels(0, 0, 4000, 3000), Crop().withAspect(AspectRatio.ORIGINAL, null, photo).pixels(photo))
        val free = Crop(width = 500_000).withAspect(AspectRatio.FREE, null, photo)
        assertEquals(500_000, free.width)
        assertEquals(null, free.lockedRatio(photo))
    }

    @Test
    fun moveStopsAtTheImageEdge() {
        val c = Crop().withAspect(AspectRatio.SQUARE, null, photo).moved(5000.0, 0.0, photo)
        assertEquals(CropPixels(1000, 0, 3000, 3000), c.pixels(photo))
        val tilted = Crop(width = 300_000, height = 300_000).withAngle(100, photo).moved(-9000.0, -9000.0, photo)
        assertTrue(tilted.fits(photo))
    }

    @Test
    fun freeEdgeStopsAtTheEdgeAndAtTheMinimum() {
        assertEquals(AspectRatio.FREE, Crop().aspect)
        val half = Crop().resized(CropHandle.RIGHT, -2000.0, 0.0, photo)
        assertEquals(CropPixels(0, 0, 2000, 3000), half.pixels(photo))
        val back = half.resized(CropHandle.RIGHT, 9000.0, 0.0, photo)
        assertEquals(CropPixels(0, 0, 4000, 3000), back.pixels(photo))
        val tiny = Crop().resized(CropHandle.BOTTOM_LEFT, 9000.0, -9000.0, photo, minPx = 100.0)
        assertEquals(CropPixels(3900, 0, 100, 100), tiny.pixels(photo))
    }

    @Test
    fun lockedCornerKeepsTheRatio() {
        val c = Crop().withAspect(AspectRatio.R4_3, true, photo)
        val smaller = c.resized(CropHandle.TOP_LEFT, 1000.0, 200.0, photo)
        val r = smaller.rect(photo)
        assertEquals(4.0 / 3, r.width / r.height, 1e-3)
        assertEquals(2000.0, r.right, 0.01)
        assertEquals(1500.0, r.bottom, 0.01)
        assertTrue(r.width < 4000)
        val edge = c.resized(CropHandle.TOP, 0.0, 600.0, photo).rect(photo)
        assertEquals(4.0 / 3, edge.width / edge.height, 1e-3)
        assertEquals(0.0, edge.centerX, 0.01)
    }

    @Test
    fun angleWithoutCropCutsWholePixelsOnlyWithoutAngle() {
        val left = Crop().resized(CropHandle.RIGHT, -2001.0, 0.0, photo)
        val px = left.pixels(photo)
        assertEquals(0, px.left)
        assertEquals(1999, px.width)
        assertFalse(Crop().withAngle(10, photo).rect(photo).width >= 4000)
    }

    @Test
    fun randomEditsAlwaysFit() {
        val rnd = Random(94)
        for (size in listOf(photo, ImageSize(1080, 2400), ImageSize(1000, 1000), ImageSize(37, 5000))) {
            var c = Crop()
            repeat(3000) {
                val upright = c.upright(size)
                val before = c
                val op = rnd.nextInt(7)
                c = when (op) {
                    0 -> c.rotatedLeft()
                    1 -> c.mirrored()
                    2 -> c.withAngle(rnd.nextInt(-450, 451), upright, 4.0)
                    3 -> c.withAspect(AspectRatio.entries.random(rnd), listOf(true, false, null).random(rnd), upright)
                    4 -> c.moved(rnd.nextDouble(-3000.0, 3000.0), rnd.nextDouble(-3000.0, 3000.0), upright)
                    else -> c.resized(CropHandle.entries.random(rnd), rnd.nextDouble(-3000.0, 3000.0),
                        rnd.nextDouble(-3000.0, 3000.0), upright, 4.0)
                }
                assertTrue("op $op: $before -> $c on $size", c.fits(c.upright(size)))
            }
        }
    }

    @Test
    fun draftKeepsTheCrop() {
        val crop = Crop(quarterTurns = 3, mirror = true, angleTenths = -35, aspect = AspectRatio.R7_5,
            landscape = false, centerX = -1234, centerY = 5678, width = 700_000, height = 650_000)
        val state = EditState.DEFAULT.with(Adjustment.EXPOSURE, 20).withCrop(crop)
        val draft = Draft("a.jpg", "image/jpeg", 1L, History().commit(state))
        val back = Draft.fromJson(draft.toJson())
        assertEquals(state, back.history.present)
        assertEquals(EditState.DEFAULT, back.history.past.single())
        assertFalse(state.isDefault)
        assertTrue(EditState.DEFAULT.withCrop(Crop()).isDefault)
    }
}
