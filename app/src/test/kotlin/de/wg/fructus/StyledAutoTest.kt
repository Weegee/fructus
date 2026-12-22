// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.render.MeasureImage
import de.wg.fructus.core.render.Primaries
import de.wg.fructus.ui.AutoStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Auto in two styles whose blocks set different sliders. The blocks here are the test's own, not the shipped ones. */
class StyledAutoTest {
    private val assets = File("../core/render/src/main/assets/shader")
    private val shipped = File(assets, "auto.json").readText()

    /** auto.json with a block `rich` that sets Shadows, which `c` does not, and Warmth, always to the same values. */
    private val json: String = run {
        val root = shipped.substringBefore("\n  \"rich\": {").trimEnd().removeSuffix(",").removeSuffix("\n}")
        fun model(value: Int) = "{\"weights\": [0.0, 0.0, 0.0], \"intercept\": $value.0, \"range\": [0, 50]}"
        "$root,\n  \"rich\": {\"sliders\": [\"shadows\", \"warmth\"], " +
            "\"protect\": {\"clipCode\": 250, \"maxClipIncrease\": 0.002, \"p99Limit\": 0.9468}, " +
            "\"features\": {\"mean\": [0.0, 0.0, 0.0], \"std\": [1.0, 1.0, 1.0]}, " +
            "\"models\": {\"shadows\": ${model(20)}, \"warmth\": ${model(7)}}}\n}\n"
    }

    private val auto = StyledAuto(json, File(assets, "sliders.json").readText())
    private val asked = ArrayList<Map<String, Int>>()

    private fun compute(style: AutoStyle, state: EditState) = auto.compute(
        style, state, Primaries.SRGB, exposureBiasEv = 0.0, gainMap = false, prepare = {},
    ) { sliders ->
        asked.add(sliders)
        MeasureImage(8, 8, FloatArray(8 * 8 * 4) { 0.2f })
    }

    @Test
    fun theSlidersOfEveryStyleAreOwned() {
        assertTrue("shadows" in auto.owned)
        assertTrue("warmth" in auto.owned)
        assertEquals(auto.owned, compute(AutoStyle.BRIGHT, EditState.DEFAULT).keys)
        assertEquals(auto.owned, compute(AutoStyle.RICH, EditState.DEFAULT).keys)
    }

    /** What Rich set on Shadows goes away with Bright, and Bright does not measure on top of it. */
    @Test
    fun aChangeOfStyleLeavesNoSliderOfTheOtherOne() {
        val rich = compute(AutoStyle.RICH, EditState.DEFAULT)
        assertNotEquals(0, rich["shadows"])
        assertEquals(7, rich["warmth"])
        asked.clear()
        val after = rich.entries.fold(EditState.DEFAULT) { s, (key, v) -> s.with(Adjustment.ofKey(key)!!, v) }
        val bright = compute(AutoStyle.BRIGHT, after)
        assertEquals(0, bright["shadows"])
        assertFalse(asked.first().containsKey("shadows"))
        assertEquals(compute(AutoStyle.BRIGHT, EditState.DEFAULT), bright)
    }

    /** A slider no style sets stays part of what Auto measures. */
    @Test
    fun otherSlidersAreMeasuredAsSet() {
        compute(AutoStyle.RICH, EditState.DEFAULT.with(Adjustment.CLARITY, 40))
        assertEquals(40, asked.first()["clarity"])
    }
}
