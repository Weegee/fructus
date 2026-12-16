// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.LocalSliders
import de.wg.fructus.core.render.PixelRect
import de.wg.fructus.core.render.PixelSize
import de.wg.fructus.core.render.PointSliders
import de.wg.fructus.core.render.SpatialSliders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RenderMappingTest {
    private val sizes = listOf(ImageSize(4000, 3000), ImageSize(8160, 6120)) // 12 and 50 MP

    @Test
    fun anUntouchedEditKeepsTheExactPath() {
        for (s in sizes) {
            val g = EditState().toRenderParams(s).geometry
            assertNull(g.crop)
            assertEquals(0.0, g.angle, 0.0)
            assertEquals(0, g.quarterTurns)
        }
    }

    @Test
    fun thePointSlidersPassTheirValuesOn() {
        var state = EditState()
        val tools = listOf(
            Adjustment.EXPOSURE, Adjustment.BLACK_POINT, Adjustment.BRIGHTNESS, Adjustment.CONTRAST, Adjustment.HIGHLIGHTS,
            Adjustment.SHADOWS, Adjustment.SATURATION, Adjustment.VIBRANCE, Adjustment.WARMTH, Adjustment.TINT,
        )
        for ((i, tool) in tools.withIndex()) state = state.with(tool, i + 1)
        assertEquals(PointSliders(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), state.toRenderParams(sizes[0]).sliders)
    }

    @Test
    fun theSpatialSlidersPassTheirValuesOn() {
        val state = EditState().with(Adjustment.SHARPNESS, 50).with(Adjustment.VIGNETTE, -40)
        assertEquals(SpatialSliders(sharpness = 50, vignette = -40), state.toRenderParams(sizes[0]).spatial)
        assertEquals(PointSliders(), state.toRenderParams(sizes[0]).sliders)
        assertEquals(SpatialSliders(), EditState().toRenderParams(sizes[0]).spatial)
    }

    @Test
    fun theLocalSlidersPassTheirValuesOn() {
        val state = EditState().with(Adjustment.BRILLIANCE, -30).with(Adjustment.CLARITY, 20).with(Adjustment.NOISE, 10)
        assertEquals(LocalSliders(brilliance = -30, definition = 20, noise = 10), state.toRenderParams(sizes[0]).local)
        assertEquals(PointSliders(), state.toRenderParams(sizes[0]).sliders)
        assertEquals(SpatialSliders(), state.toRenderParams(sizes[0]).spatial)
        assertEquals(LocalSliders(), EditState().toRenderParams(sizes[0]).local)
    }

    @Test
    fun theExportHasThePixelSizeOfTheCrop() { // T-RES-1
        for (s in sizes) for (turns in 0..3) {
            val crop = Crop(quarterTurns = turns, mirror = turns % 2 == 0, angleTenths = if (turns == 3) -35 else 0,
                centerX = 20_000, centerY = -10_000, width = 600_000, height = 450_000)
            val params = EditState().withCrop(crop).toRenderParams(s)
            val expected = crop.pixels(crop.upright(s))
            assertEquals(PixelSize(expected.width, expected.height), params.geometry.outputSize(PixelSize(s.width, s.height)))
            assertEquals(PixelRect(expected.left, expected.top, expected.width, expected.height), params.geometry.crop)
            assertEquals(crop.angleDegrees, params.geometry.angle, 0.0)
            assertEquals(turns, params.geometry.quarterTurns)
        }
    }

    @Test
    fun aTurnWithoutCropKeepsTheUprightSize() {
        val params = EditState().withCrop(Crop(quarterTurns = 1)).toRenderParams(ImageSize(4000, 3000))
        assertNull(params.geometry.crop)
        assertEquals(PixelSize(3000, 4000), params.geometry.outputSize(PixelSize(4000, 3000)))
    }

    @Test
    fun theCropViewGetsOnlyTurnsAndMirror() {
        val crop = Crop(quarterTurns = 2, mirror = true, angleTenths = 120, centerX = 10_000, width = 500_000, height = 500_000)
        val g = EditState().withCrop(crop).toRenderParams(ImageSize(4000, 3000), angleAndCrop = false).geometry
        assertEquals(2, g.quarterTurns)
        assertEquals(true, g.mirror)
        assertNull(g.crop)
        assertEquals(0.0, g.angle, 0.0)
    }

    @Test
    fun withZeroedSetsOnlyTheNamedSlidersToZero() {
        val s = EditState().with(Adjustment.EXPOSURE, 30).with(Adjustment.TINT, -8).with(Adjustment.VIGNETTE, 20).withFilter("sunny")
        val z = s.withZeroed(listOf("exposure", "tint", "no_such_slider"))
        assertEquals(0, z[Adjustment.EXPOSURE])
        assertEquals(0, z[Adjustment.TINT])
        assertEquals(20, z[Adjustment.VIGNETTE])
        assertEquals("sunny", z.filter)
        assertEquals(s, s.withZeroed(emptyList()))
    }
}
