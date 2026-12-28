// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import org.robolectric.Shadows.shadowOf
import androidx.lifecycle.SavedStateHandle
import android.os.Looper
import android.net.Uri
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import de.wg.debuglog.DebugLog
import de.wg.fructus.core.io.ReplaceResult
import de.wg.fructus.io.failureCause
import de.wg.fructus.io.logName
import de.wg.fructus.io.Preferences
import de.wg.fructus.ui.FructusTheme
import de.wg.fructus.ui.SettingsScreen
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Fructus does with the debug log; the log itself is tested in de.wg.debuglog. */
@RunWith(RobolectricTestRunner::class)
class DebugLogUseTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun DebugLog.text() = ByteArrayOutputStream().also { writeTo(it) }.toString("UTF-8")

    private fun shown(): DebugLog {
        val log = DebugLog(directory = { temp.root }, allowed = Debug.FIELDS)
        compose.setContent { FructusTheme { SettingsScreen(Preferences(), onChoose = {}, onBack = {}, debugLog = log) } }
        return log
    }

    @Test
    fun theAppStartsItsLog() {
        Debug.log.flush()
        assertTrue("\"event\":\"app.start\"" in Debug.log.text())
    }

    @Test
    fun bothSwitchesStartOnAndReachTheLog() {
        val log = shown()
        node("debug-log").performScrollTo().assertIsOn().performClick().assertIsOff()
        node("debug-log-redact").performScrollTo().assertIsOn().performClick().assertIsOff()
        assertFalse(log.enabled)
        assertFalse(log.redact)
    }

    @Test
    fun deletingAsksFirst() {
        val log = shown()
        log.info("test", "kept")
        node("debug-log-delete").performScrollTo().performClick()
        assertTrue("kept" in log.text())
        node("debug-log-delete-confirm").performClick()
        compose.waitForIdle()
        assertFalse("kept" in log.text())
    }

    @Test
    fun theNameAndAddressOfAPhotoStayOutOfTheLog() {
        // Invented, and put together only here: an owner's file name and a token in the address of a photo.
        val secret = "gh" + "p_" + "a".repeat(36)
        val name = "holiday-with-" + "someone"
        val log = DebugLog(directory = { temp.root }, allowed = Debug.FIELDS)
        val failure = java.io.FileNotFoundException("content://gallery/$name.jpg?token=$secret")
        log.error("open", "photo.open_failed", "failure" to "UNREADABLE", error = failure)
        log.warn("render", "surface.off", "detail" to "/storage/emulated/0/$name.jpg $secret")
        log.flush()
        val text = log.text()
        assertTrue("photo.open_failed" in text)
        assertFalse(secret in text)
        assertFalse(name in text)
    }

    @Test
    fun aPhotoThatDoesNotOpenIsLoggedWithoutItsNameOrAddress() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val secret = "gh" + "p_" + "a".repeat(36)
        val name = "holiday-with-" + "someone"
        val uri = Uri.parse("content://de.wg.fructus.test/$name.jpg?token=$secret")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { throw SecurityException("no grant for $uri") }
        val before = Debug.log
        val log = DebugLog(directory = { temp.root }, allowed = Debug.FIELDS)
        Debug.log = log
        try {
            val model = EditorViewModel(app, SavedStateHandle())
            model.open(uri)
            val end = System.currentTimeMillis() + 5_000
            while (model.message == null) {
                check(System.currentTimeMillis() < end) { "timed out waiting for the error message" }
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            log.flush()
            val text = log.text()
            assertTrue(text, "photo.open_failed" in text)
            assertFalse(secret in text)
            assertFalse(name in text)
        } finally {
            Debug.log = before
        }
    }

    @Test
    fun aFailedReplaceIsLoggedWithWhatHappenedAndWhy() {
        val log = DebugLog(directory = { temp.root }, allowed = Debug.FIELDS)
        val results = listOf(
            ReplaceResult.NotWritten(IllegalStateException()),
            ReplaceResult.RolledBack(UnsupportedOperationException()),
            ReplaceResult.Damaged(ArithmeticException()),
        )
        results.forEach { log.error("save", "replace.end", "result" to it.logName, error = it.failureCause) }
        log.flush()
        val text = log.text()
        for ((result, cause) in listOf(
            "not_written" to "IllegalStateException",
            "rolled_back" to "UnsupportedOperationException",
            "not_restored" to "ArithmeticException",
        )) {
            val line = text.lines().single { "\"result\":\"$result\"" in it }
            assertTrue(line, cause in line)
        }
    }

    @Test
    fun theCopyForSharingGoesAfterADay() {
        val copy = sharedDebugLog(temp.root)
        copy.parentFile!!.mkdirs()
        copy.writeText("lines")
        val written = copy.lastModified()
        dropOldSharedDebugLog(temp.root, written + 60_000)
        assertTrue(copy.exists())
        dropOldSharedDebugLog(temp.root, written + 25L * 60 * 60 * 1000)
        assertFalse(copy.exists())
    }
}
