// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test

/** The release icon is a dark mark on pink, swapped at night; a dev build inverts each colour and is called Fructus Dev. */
class LauncherIconTest {
    private fun elements(path: String, tag: String): List<org.w3c.dom.Element> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
    }

    private fun named(path: String, tag: String): Map<String, String> =
        elements(path, tag).associate { it.getAttribute("name") to it.textContent }

    private fun assertColours(path: String, background: String, symbol: String) {
        val c = named(path, "color")
        assertEquals(background, c["ic_launcher_background"])
        assertEquals(symbol, c["ic_launcher_symbol"])
    }

    @Test
    fun theReleaseIconIsADarkMarkOnPinkAndInvertedAtNight() {
        assertColours("src/main/res/values/colors.xml", "#FF91AF", "#1C1B1F")
        assertColours("src/main/res/values-night/colors.xml", "#1C1B1F", "#FF91AF")
    }

    @Test
    fun theDevIconInvertsTheReleaseColours() {
        assertColours("src/dev/res/values/colors.xml", "#006E50", "#E3E4E0")
        assertColours("src/dev/res/values-night/colors.xml", "#E3E4E0", "#006E50")
    }

    @Test
    fun theDevBuildIsCalledFructusDev() {
        val dev = elements("src/dev/res/values/strings.xml", "string")
        assertEquals(1, dev.size)
        assertEquals("app_name", dev[0].getAttribute("name"))
        assertEquals("Fructus Dev", dev[0].textContent)
        assertEquals("false", dev[0].getAttribute("translatable"))
        assertEquals("Fructus", named("src/main/res/values/strings.xml", "string")["app_name"])
    }

    @Test
    fun theForegroundTakesItsColourFromTheResource() {
        val paths = elements("src/main/res/drawable/ic_launcher_foreground.xml", "path")
        assertEquals(true, paths.isNotEmpty())
        for (p in paths) assertEquals("@color/ic_launcher_symbol", p.getAttribute("android:fillColor"))
    }

    @Test
    fun theDevOverlayChangesNothingElse() {
        val root = File("src/dev/res")
        val files = root.walk().filter { it.isFile }.map { it.relativeTo(root).path }.sorted().toList()
        assertEquals(listOf("values-night/colors.xml", "values/colors.xml", "values/strings.xml"), files)
    }
}
