// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test

/** The release icon is a pink mark on dark ink; a dev build keeps the former colours and is called Fructus Dev. */
class LauncherIconTest {
    private fun elements(path: String, tag: String): List<org.w3c.dom.Element> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path)).getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as org.w3c.dom.Element }
    }

    private fun named(path: String, tag: String): Map<String, String> =
        elements(path, tag).associate { it.getAttribute("name") to it.textContent }

    @Test
    fun theReleaseIconIsAPinkMarkOnDarkInk() {
        val c = named("src/main/res/values/colors.xml", "color")
        assertEquals("#1C1B1F", c["ic_launcher_background"])
        assertEquals("#FF91AF", c["ic_launcher_symbol"])
    }

    @Test
    fun theDevIconKeepsTheFormerColours() {
        val c = named("src/dev/res/values/colors.xml", "color")
        assertEquals("#FF91AF", c["ic_launcher_background"])
        assertEquals("#1C1B1F", c["ic_launcher_symbol"])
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
        assertEquals(listOf("values/colors.xml", "values/strings.xml"), files)
    }
}
