// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor

/** Step 12 with an angle: the mapping from output texels to source positions (T-RES-1, T-COL-1, T-HDR-1). */
class StraightGeometryTest {
    private val source = PixelSize(53, 37)
    private val angles = listOf(-45.0, -12.3, 0.1, 7.0, 45.0)

    @Test
    fun angleZeroIsTheExactPath() { // T-COL-1: no resampling without an angle
        for (turns in 0..3) for (mirror in listOf(false, true)) for (crop in listOf(null, PixelRect(2, 3, 11, 17))) {
            val g = Geometry(turns, mirror, crop)
            assertFalse(g.isStraight)
            val out = g.outputSize(source)
            for (y in 0 until out.height) for (x in 0 until out.width) {
                val t = g.sourceTexel(source, x, y)
                assertEquals(Point(t.x.toDouble(), t.y.toDouble()), g.sourcePosition(source, x, y))
            }
        }
    }

    @Test
    fun outputHasTheCropSizeWithAnAngle() { // T-RES-1
        for (s in listOf(PixelSize(4000, 3000), PixelSize(8160, 6120))) for (turns in 0..3) for (angle in angles) {
            assertEquals(PixelSize(1234, 567), Geometry(turns, true, PixelRect(10, 20, 1234, 567), angle).outputSize(s))
            // the crop may poke out of the upright image by under a pixel
            assertEquals(PixelSize(s.width, s.height).let { if (turns % 2 == 1) PixelSize(it.height, it.width) else it },
                Geometry(turns, false, null, angle).outputSize(s))
            val up = Geometry(turns).uprightSize(s)
            assertEquals(PixelSize(up.width + 1, up.height), Geometry(turns, false, PixelRect(-1, 0, up.width + 1, up.height), angle).outputSize(s))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun withoutAnAngleACropOutsideTheImageIsStillRejected() {
        Geometry(crop = PixelRect(-1, 0, 10, 10)).outputSize(source)
    }

    @Test
    fun aQuarterTurnByAngleEqualsTheExactTurn() {
        val square = PixelSize(37, 37)
        for ((angle, turns, size) in listOf(Triple(90.0, 1, square), Triple(-90.0, 3, square), Triple(180.0, 2, source), Triple(-180.0, 2, source))) {
            val straight = Geometry(0, false, null, angle)
            val exact = Geometry(turns)
            val out = exact.outputSize(size)
            assertEquals(out, straight.outputSize(size))
            for (y in 0 until out.height) for (x in 0 until out.width) {
                val a = straight.sourcePosition(size, x, y)
                val b = exact.sourceTexel(size, x, y)
                assertEquals("$angle at $x,$y", b.x.toDouble(), a.x, 1e-9)
                assertEquals("$angle at $x,$y", b.y.toDouble(), a.y, 1e-9)
            }
        }
    }

    @Test
    fun aPositiveAngleTurnsThePictureClockwise() {
        // The output texel right of the centre takes its colour from above the centre: the picture moved down on that side.
        val size = PixelSize(41, 41)
        val p = Geometry(angle = 20.0).uprightSample(size, 30, 20)
        assertTrue(p.y < 20.0)
        assertTrue(p.x < 30.0)
        // and at angle 0 it is the texel itself
        assertEquals(Point(30.0, 20.0), Geometry().uprightSample(size, 30, 20))
    }

    @Test
    fun samplesStayInsideTheImage() {
        val g = Geometry(1, true, PixelRect(-1, -1, 40, 55), 31.0)
        val out = g.outputSize(source)
        val up = g.uprightSize(source)
        for (y in 0 until out.height) for (x in 0 until out.width) {
            val p = g.uprightSample(source, x, y)
            assertTrue(p.x in 0.0..(up.width - 1.0) && p.y in 0.0..(up.height - 1.0))
        }
    }

    @Test
    fun sourceRegionHoldsEveryTexelTheKernelReads() {
        for (turns in 0..3) for (mirror in listOf(false, true)) for (angle in angles) {
            val up = Geometry(turns).uprightSize(source)
            for (crop in listOf(null, PixelRect(-1, 0, up.width / 2, up.height - 3), PixelRect(5, 4, up.width - 7, up.height / 2))) {
                val g = Geometry(turns, mirror, crop, angle)
                val out = g.outputSize(source)
                val tiles = listOf(PixelRect(0, 0, out.width, out.height), PixelRect(out.width / 3, out.height / 4, maxOf(1, out.width / 3), maxOf(1, out.height / 2)))
                for (tile in tiles) {
                    val r = g.sourceRegion(source, tile)
                    assertTrue(r.left >= 0 && r.top >= 0 && r.right <= source.width && r.bottom <= source.height)
                    for (y in tile.top until tile.bottom) for (x in tile.left until tile.right) {
                        val p = g.sourcePosition(source, x, y)
                        val x0 = maxOf(0, floor(p.x).toInt() - KERNEL_BEFORE)
                        val x1 = minOf(source.width - 1, floor(p.x).toInt() + KERNEL_AFTER)
                        val y0 = maxOf(0, floor(p.y).toInt() - KERNEL_BEFORE)
                        val y1 = minOf(source.height - 1, floor(p.y).toInt() + KERNEL_AFTER)
                        assertTrue("$g $tile at $x,$y: $r", x0 >= r.left && x1 < r.right && y0 >= r.top && y1 < r.bottom)
                    }
                }
            }
        }
    }

    @Test
    fun tilesWithAnAngleStayInsideTheTextureLimit() {
        assertEquals(2048, tileLimit(Geometry(), 2048))
        for (angle in angles) {
            val g = Geometry(angle = angle)
            val tile = tileLimit(g, 4096)
            val spread = abs(g.angleCos) + abs(g.angleSin)
            assertTrue(tile * spread + KERNEL_BEFORE + KERNEL_AFTER <= 4096)
            assertTrue(tile >= 4096 / 2 - 20)
        }
    }

    @Test
    fun scaledGeometryKeepsAngleCentreAndProportions() {
        val full = PixelSize(4000, 3000)
        val preview = PixelSize(2000, 1500)
        val g = Geometry(0, false, PixelRect(400, 300, 2000, 1500), -3.5).scaled(full, preview)
        assertEquals(-3.5, g.angle, 0.0)
        assertEquals(PixelRect(200, 150, 1000, 750), g.crop)
        // odd turns: the upright size is the source turned, and so is the factor
        val turned = Geometry(1, true, PixelRect(300, 400, 1500, 2000), 6.0).scaled(full, preview)
        assertEquals(PixelRect(150, 200, 750, 1000), turned.crop)
        // unscaled stays
        val same = Geometry(0, false, PixelRect(3, 4, 50, 60), 1.0)
        assertEquals(same, same.scaled(full, full))
        // without an angle the scaled crop stays inside the picture
        val edge = Geometry(crop = PixelRect(3001, 2001, 999, 999)).scaled(full, PixelSize(401, 301))
        val c = edge.crop!!
        assertTrue(c.right <= 401 && c.bottom <= 301 && c.left >= 0 && c.top >= 0)
        edge.outputSize(PixelSize(401, 301))
    }

    @Test
    fun gainmapGeometryKeepsTheAngleAndTheCropMayPokeOut() { // T-HDR-1
        val image = PixelSize(4000, 3000)
        val gainmap = PixelSize(1000, 750)
        val g = Geometry(0, false, PixelRect(-1, 0, 4001, 3000), 4.0).forGainmap(image, gainmap)
        assertEquals(4.0, g.angle, 0.0)
        assertEquals(PixelRect(-1, 0, 1001, 750), g.crop) // -0.25 widens to -1, 1000 stays
        assertEquals(PixelSize(1001, 750), g.outputSize(gainmap))
        // without a crop the geometry stays
        val whole = Geometry(angle = 4.0)
        assertEquals(whole, whole.forGainmap(image, gainmap))
    }

    @Test
    fun bilinearResampleKeepsAFlatMapAndTurnsLikeTheExactPath() {
        val size = PixelSize(30, 30)
        val flat = ByteArray(30 * 30 * 4) { 117 }
        for (angle in angles) {
            val out = resampleBilinear(flat, size, 4, Geometry(angle = angle))
            assertTrue(out.all { it.toInt() == 117 })
        }
        val noisy = ByteArray(30 * 30) { i -> ((i * 37) % 251).toByte() }
        val turned = resampleBilinear(noisy, size, 1, Geometry(0, false, null, 90.0))
        val exact = Geometry(1)
        val expected = ByteArray(30 * 30) { i -> noisy[exact.sourceTexel(size, i % 30, i / 30).let { it.y * 30 + it.x }] }
        assertArrayEquals(expected, turned)
    }

    @Test
    fun bilinearResampleMixesNeighboursByDistance() {
        // Rotating a horizontal ramp by 45 degrees must never leave the range of the ramp.
        val size = PixelSize(40, 40)
        val ramp = ByteArray(40 * 40) { i -> ((i % 40) * 6).toByte() }
        val out = resampleBilinear(ramp, size, 1, Geometry(angle = 45.0))
        val values = out.map { it.toInt() and 0xff }
        assertTrue(values.min() >= 0 && values.max() <= 39 * 6)
        assertEquals(40 * 40, out.size)
    }

    @Test
    fun theExtraMarginGrowsTheRegionOnEverySideUntilTheImageEnds() {
        for (angle in angles) {
            val g = Geometry(0, false, null, angle)
            val out = g.outputSize(source)
            val tile = PixelRect(out.width / 3, out.height / 4, maxOf(1, out.width / 3), maxOf(1, out.height / 2))
            val plain = g.sourceRegion(source, tile)
            val wide = g.sourceRegion(source, tile, 64)
            assertEquals(maxOf(0, plain.left - 64), wide.left)
            assertEquals(maxOf(0, plain.top - 64), wide.top)
            assertEquals(minOf(source.width, plain.right + 64), wide.right)
            assertEquals(minOf(source.height, plain.bottom + 64), wide.bottom)
        }
    }
}
