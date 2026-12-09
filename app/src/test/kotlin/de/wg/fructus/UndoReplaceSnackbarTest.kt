// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Static guard: Undo after "Replace original" stays reachable until the next action or until it is closed. */
class UndoReplaceSnackbarTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private val source = File(root, "app/src/main/kotlin/de/wg/fructus/MainActivity.kt").readText()

    @Test
    fun theUndoMessageHasNoTimeoutAndCanBeClosed() {
        val call = source.substringAfter("actionLabel = undo").substringBefore(")")
        assertTrue(call.contains("duration = SnackbarDuration.Indefinite"))
        assertTrue(call.contains("withDismissAction = true"))
        assertFalse(source.contains("SnackbarDuration.Long"))
        assertFalse(source.contains("SnackbarDuration.Short"))
    }

    @Test
    fun aNewMessageClosesTheOneOnScreen() {
        assertEquals(2, Regex("currentSnackbarData\\?\\.dismiss\\(\\)").findAll(source).count())
    }
}
