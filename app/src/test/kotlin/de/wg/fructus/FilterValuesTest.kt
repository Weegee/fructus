// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.render.FilterKeys
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The sliders a filter computes on top of the person's: the sum of bench/filtermap.py (KEY-check.json). */
@RunWith(RobolectricTestRunner::class)
class FilterValuesTest {
    private fun ints(m: JSONObject): Map<String, Int> = m.keys().asSequence().associateWith { m.getInt(it) }

    private fun state(sliders: Map<String, Int>, strength: Int, auto: Map<String, Int> = emptyMap(), filter: String = "athletic") =
        (sliders.keys + auto.keys).fold(EditState().withFilter(filter, strength)) { s, k ->
            s.withParts(Adjustment.ofKey(k)!!, hand = sliders[k] ?: 0, auto = auto[k] ?: 0)
        }

    private fun EditState.values() = Adjustment.entries.associate { it.key to this[it] }

    @Test
    fun theSumIsThatOfTheBenchTwin() {
        for (filter in FilterKeys.COMPUTED) {
            val check = JSONObject(File("../bench/reference/$filter-check.json").readText())
            val values = ints(check.getJSONArray("cases").getJSONObject(0).getJSONObject("values"))
            val cases = check.getJSONArray("effective")
            assertEquals(9, cases.length())
            for (i in 0 until cases.length()) {
                val case = cases.getJSONObject(i)
                val strength = case.getInt("strength")
                val shown = state(ints(case.getJSONObject("current")), strength, ints(case.getJSONObject("auto")), filter).withFilterValues(values)
                assertEquals("$filter $case", state(ints(case.getJSONObject("sliders")), strength).values(), shown.values())
            }
        }
    }

    /** At full strength a photo looks the same whether Auto ran before the filter or not. */
    @Test
    fun autoBeforeTheFilterChangesNothingAtFullStrength() {
        val values = mapOf("exposure" to 20, "contrast" to 9)
        val plain = state(emptyMap(), 100).withFilterValues(values).values()
        assertEquals(plain, state(emptyMap(), 100, auto = mapOf("exposure" to 31, "shadows" to -12)).withFilterValues(values).values())
    }

    @Test
    fun theStrengthScalesAndTheRangesHold() {
        val edit = state(mapOf("exposure" to 90, "sharpness" to 30), 50)
        val shown = edit.withFilterValues(mapOf("exposure" to 40, "black_point" to -5, "unknown" to 9))
        assertEquals(100, shown[Adjustment.EXPOSURE])
        assertEquals(-2, shown[Adjustment.BLACK_POINT])
        assertEquals(30, shown[Adjustment.SHARPNESS])
        // The person's edit is a value of its own and stays as it was.
        assertEquals(90, edit[Adjustment.EXPOSURE])
        assertEquals(0, edit[Adjustment.BLACK_POINT])
    }

    @Test
    fun atStrengthZeroTheSlidersAreThoseOfThePerson() {
        val edit = state(mapOf("contrast" to 12), 0)
        assertEquals(edit, edit.withFilterValues(mapOf("contrast" to 40, "warmth" to 7)))
    }
}
