// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.render.AutoAdjust
import de.wg.fructus.core.render.AutoInput
import de.wg.fructus.core.render.MeasureImage
import de.wg.fructus.core.render.Primaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Auto from the shipped `auto.json`, on a grey image. */
class AutoTest {
    private val assets = File("../core/render/src/main/assets/shader")
    private val json = File(assets, "auto.json").readText()
    private val slidersJson = File(assets, "sliders.json").readText()
    private val auto = Auto(json, slidersJson)
    private val asked = ArrayList<Map<String, Int>>()

    private val grey = { sliders: Map<String, Int> ->
        asked.add(sliders)
        MeasureImage(8, 8, FloatArray(8 * 8 * 4) { 0.2f })
    }

    private fun compute(state: EditState) =
        auto.compute(state, Primaries.SRGB, exposureBiasEv = 0.0, gainMap = false, prepare = {}, measure = grey)

    @Test
    fun autoIsRichAndOwnsLightAndColour() {
        val rich = AutoAdjust(json, slidersJson, "rich")
        assertEquals(rich.sliders, auto.sliders)
        assertTrue(Auto.OWNED.containsAll(auto.sliders))
        val values = compute(EditState.DEFAULT)
        assertEquals(Auto.OWNED, values.keys)
        val expected = rich.compute(AutoInput(emptyMap(), Primaries.SRGB, 0.0, false), grey).values
        assertEquals(expected, values.filterKeys { it in auto.sliders })
        assertEquals(setOf(0), values.filterKeys { it !in auto.sliders }.values.toSet())
    }

    /** What light and colour held before changes nothing: a second Auto gives the same values. */
    @Test
    fun theResultDoesNotDependOnLightAndColourSetBefore() {
        val first = compute(EditState.DEFAULT)
        asked.clear()
        val edited = Auto.OWNED.fold(EditState.DEFAULT) { s, key -> s.with(Adjustment.ofKey(key)!!, 30) }
        assertEquals(first, compute(edited))
        assertFalse(asked.first().keys.any { it in Auto.OWNED })
    }

    /** Every other slider stays part of what Auto measures. */
    @Test
    fun otherSlidersAreMeasuredAsSet() {
        compute(EditState.DEFAULT.with(Adjustment.CLARITY, 40))
        assertEquals(40, asked.first()["clarity"])
    }
}
