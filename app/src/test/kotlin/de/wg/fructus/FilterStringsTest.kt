// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.render.FilterKeys
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The filter names are English adjectives in every language; the rest of the filter texts are translated. */
class FilterStringsTest {
    private class Res(val text: String, val translatable: Boolean)

    private fun strings(folder: String): Map<String, Res> {
        val file = File("src/main/res/$folder/strings.xml")
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        return (0 until nodes.length).associate {
            val e = nodes.item(it) as org.w3c.dom.Element
            e.getAttribute("name") to Res(e.textContent, e.getAttribute("translatable") != "false")
        }
    }

    @Test
    fun everyFilterKeyHasAnEnglishNameThatIsNotTranslated() {
        val en = strings("values")
        for (key in FilterKeys.ALL) {
            val name = en["filter_name_$key"]
            assertTrue("no name for $key", name != null && name.text.isNotBlank())
            assertFalse("name of $key must be translatable=false", name!!.translatable)
        }
    }

    @Test
    fun noNameWithoutAKeyAndNoGermanName() {
        val named = strings("values").keys.filter { it.startsWith("filter_name_") }.map { it.removePrefix("filter_name_") }
        assertEquals(FilterKeys.ALL.sorted(), named.sorted())
        assertEquals(emptyList<String>(), strings("values-de").keys.filter { it.startsWith("filter_name_") })
    }

    @Test
    fun theOtherFilterTextsExistInBothLanguages() {
        val en = strings("values").filterKeys { it.startsWith("filter_") && !it.startsWith("filter_name_") }
        val de = strings("values-de").filterKeys { it.startsWith("filter_") && !it.startsWith("filter_name_") }
        assertTrue(en.isNotEmpty())
        assertEquals(en.keys, de.keys)
    }
}
