// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GeometryTest {
    private val sizes = listOf(PixelSize(4000, 3000), PixelSize(8160, 6120)) // 12 and 50 MP

    @Test
    fun outputHasTheUprightSizeWithoutCrop() { // T-RES-1
        for (s in sizes) {
            for (turns in 0..3) {
                val upright = if (turns % 2 == 1) PixelSize(s.height, s.width) else s
                assertEquals(upright, Geometry(turns).outputSize(s))
                assertEquals(upright, Geometry(turns, mirror = true).outputSize(s))
            }
        }
    }

    @Test
    fun outputHasTheCropSizeWithCrop() { // T-RES-1
        for (s in sizes) {
            for (turns in 0..3) {
                assertEquals(PixelSize(1234, 567), Geometry(turns, true, PixelRect(10, 20, 1234, 567)).outputSize(s))
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun cropOutsideTheImageIsRejected() {
        Geometry(1, crop = PixelRect(0, 0, 4000, 3000)).outputSize(PixelSize(4000, 3000))
    }

    @Test
    fun everyOutputTexelMapsToADistinctSourceTexel() {
        val source = PixelSize(7, 5)
        for (turns in 0..3) {
            for (mirror in listOf(false, true)) {
                val geo = Geometry(turns, mirror)
                val out = geo.outputSize(source)
                val seen = HashSet<Texel>()
                for (y in 0 until out.height) for (x in 0 until out.width) {
                    val t = geo.sourceTexel(source, x, y)
                    assertTrue(t.x in 0 until source.width && t.y in 0 until source.height)
                    seen += t
                }
                assertEquals(35, seen.size)
            }
        }
    }

    @Test
    fun quarterTurnClockwiseMovesTheTopLeftToTheTopRight() {
        val source = PixelSize(4, 2)
        assertEquals(Texel(0, 1), Geometry(1).sourceTexel(source, 0, 0))
        assertEquals(Texel(0, 0), Geometry(1).sourceTexel(source, 1, 0))
    }

    @Test
    fun affineMatchesTheTexelMap() {
        val source = PixelSize(53, 37)
        for (turns in 0..3) for (mirror in listOf(false, true)) {
            val geo = Geometry(turns, mirror, PixelRect(2, 3, 11, 17))
            val (o, ax, ay) = geo.affine(source)
            for (y in 0 until 17) for (x in 0 until 11) {
                assertEquals(geo.sourceTexel(source, x, y), Texel(o.x + x * ax.x + y * ay.x, o.y + x * ax.y + y * ay.y))
            }
        }
    }

    @Test
    fun sourceRegionHoldsEveryTexelOfTheTile() {
        val source = PixelSize(53, 37)
        val geo = Geometry(3, true, PixelRect(1, 2, 30, 40))
        val tile = PixelRect(5, 7, 16, 16)
        val region = geo.sourceRegion(source, tile)
        for (y in tile.top until tile.bottom) for (x in tile.left until tile.right) {
            val t = geo.sourceTexel(source, x, y)
            assertTrue(t.x in region.left until region.right && t.y in region.top until region.bottom)
        }
        assertEquals(16 * 16, region.width * region.height)
    }

    @Test
    fun matchesTheMesaBenchOnTheReferenceCase() {
        // bench/fructus_render.py uses the same map; this pins one value of the turn-mirror-crop case.
        val geo = Geometry(1, true, PixelRect(3, 5, 40, 30))
        assertEquals(Texel(5, 3), geo.sourceTexel(PixelSize(96, 64), 0, 0))
    }

    @Test
    fun chainRunsSteps1_2_4_6_8_10_11_12_13_14_15InOrder() {
        val chain = File("src/main/assets/shader/chain.json").readText()
        val steps = Regex("\"step\": (\\d+)").findAll(chain).map { it.groupValues[1].toInt() }.toList()
        assertEquals(steps.sorted(), steps)
        assertEquals(listOf(1, 2, 4, 6, 8, 10, 11, 12, 13, 14, 15), steps.distinct())
        assertEquals(4, steps.count { it == 13 })
    }
}
