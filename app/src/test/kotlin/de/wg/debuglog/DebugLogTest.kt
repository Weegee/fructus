// SPDX-License-Identifier: GPL-3.0-or-later
// Belongs to DebugLog.kt and is copied with it unchanged; needs JUnit 4 only.
// A copy adds one line here and changes nothing else: "Copied from Metron, commit <hash>".
// Copied from Metron, commit 60739ad
package de.wg.debuglog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.util.Base64

class DebugLogTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val dir: File by lazy { File(temp.root, "debuglog") }
    // The real time: the age of a file is compared with this clock.
    private var now = System.currentTimeMillis()

    private fun log(maxBytes: Long = 1_000_000, files: Int = 5) = DebugLog(
        directory = { dir },
        allowed = setOf("result", "n"),
        header = { listOf("version" to "1.2.3") },
        maxFileBytes = maxBytes,
        maxFiles = files,
        clock = { now },
    )

    private fun DebugLog.text(): String = ByteArrayOutputStream().also { writeTo(it) }.toString("UTF-8")

    private fun DebugLog.lines(): List<String> = text().lines().filter { it.isNotEmpty() }

    @Test
    fun everyLineHasTheCommonFieldsAndTheFileStartsWithAHeader() {
        val log = log()
        log.info("sync", "sync.end", "result" to "ok", "n" to 3)
        val lines = log.lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0], "\"event\":\"run.header\"" in lines[0] && "\"version\":\"1.2.3\"" in lines[0])
        for (field in listOf("\"ts\":\"20", "\"mono_ms\":", "\"sev\":\"INFO\"", "\"comp\":\"sync\"", "\"run\":\"", "\"n\":3")) {
            assertTrue(field, field in lines[1])
        }
    }

    @Test
    fun switchedOffNothingIsWrittenAndTheChoiceStays() {
        val log = log()
        log.enabled = false
        log.debug("a", "quiet")
        log.info("a", "quiet")
        log.error("a", "quiet", error = IllegalStateException())
        log.flush()
        assertEquals("", log.text())
        assertFalse(log().enabled)
        log.enabled = true
        log.info("a", "loud")
        assertFalse("quiet" in log.text())
        assertTrue("loud" in log.text())
    }

    @Test
    fun sizeAndNumberOfFilesStayWithinTheLimit() {
        val log = log(maxBytes = 2000, files = 3)
        repeat(500) {
            log.info("a", "step", "n" to it)
            log.flush()
        }
        val files = dir.listFiles()!!.filter { it.name.endsWith(".jsonl") }
        assertEquals(3, files.size)
        assertTrue(files.all { it.length() <= 2000 })
        assertTrue("\"n\":499" in log.text())
        assertTrue(log.lines().first().contains("run.header"))
    }

    @Test
    fun oldFilesGo() {
        val log = log()
        log.info("a", "old")
        log.flush()
        File(dir, "debug.jsonl").setLastModified(now)
        now += 20L * 24 * 3600 * 1000
        log.info("a", "new")
        assertFalse("\"event\":\"old\"" in log.text())
        assertTrue("\"event\":\"new\"" in log.text())
    }

    @Test
    fun debugLinesAppearOnlyWithAnError() {
        val log = log()
        log.debug("a", "detail")
        log.info("a", "one")
        assertFalse("detail" in log.text())
        log.error("a", "broke")
        val text = log.text()
        assertTrue(text.indexOf("detail") in 0 until text.indexOf("broke"))
    }

    @Test
    fun repetitionsBecomeACount() {
        val log = log()
        repeat(5) { log.info("a", "poll") }
        log.info("a", "done")
        val lines = log.lines()
        assertEquals(1, lines.count { "\"event\":\"poll\"" in it })
        assertTrue(lines.any { "log.repeated" in it && "\"count\":4" in it })
    }

    @Test
    fun aFailingStorageNeverReachesTheCaller() {
        // A file where the folder should be: every write fails.
        temp.newFile("debuglog").writeText("x")
        val log = log()
        log.info("a", "lost")
        log.error("a", "lost", error = RuntimeException())
        log.clear()
        log.enabled = false
        assertTrue(log.flush())
    }

    @Test
    fun aLockedStorageGetsNothing() {
        var unlocked = false
        val log = DebugLog(directory = { if (unlocked) dir else null })
        log.info("a", "locked")
        log.flush()
        assertFalse(dir.exists())
        unlocked = true
        log.info("a", "open")
        assertTrue("open" in log.text())
        assertFalse("locked" in log.text())
    }

    @Test
    fun aCrashIsWrittenAtOnceAndPassedOn() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var passedOn: Throwable? = null
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passedOn = e }
            val log = log()
            log.installCrashHandler()
            log.debug("a", "just_before")
            val crash = IllegalStateException("boom")
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), crash)
            val written = File(dir, "debug.jsonl").readText()
            assertTrue("\"sev\":\"FATAL\"" in written && "IllegalStateException" in written && "just_before" in written)
            assertEquals(crash, passedOn)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun theExitOfTheRunBeforeIsReportedOnce() {
        log().apply { info("a", "first run") }.flush()
        val exits = listOf(
            DebugLog.Exit("anr", failed = true, atMs = now - 1),
            DebugLog.Exit("crash", failed = true, atMs = now + 10),
        )
        now += 1000
        val second = log()
        second.reportPreviousExits { exits }
        val reported = second.lines().filter { "run.previous_exit" in it }
        assertEquals(1, reported.size)
        assertTrue("\"reason\":\"crash\"" in reported[0] && "\"sev\":\"ERROR\"" in reported[0])
    }

    @Test
    fun deletingLeavesTheSwitches() {
        val log = log()
        log.redact = false
        log.info("a", "gone")
        log.flush()
        log.clear()
        assertEquals("", log.text())
        assertFalse(log.redact)
    }

    @Test
    fun withRedactionUnknownFieldsMessagesAndPrivateDataAreLeftOut() {
        val log = log()
        log.info("a", "e", "name" to "Somebody Invented", "result" to "mail somebody@example.org from 192.0.2.7 and 192.0.2.7")
        log.info("a", "f", "result" to "https://files.example.org/somebody/x /data/user/0/org.example.app/files /sdcard/somebody.txt")
        log.error("a", "g", error = IllegalStateException("Somebody Invented"))
        val text = log.text()
        for (private in listOf("Somebody", "somebody", "example.org", "192.0.2.7", "org.example.app")) assertFalse(private, private in text)
        assertTrue("host-1 and host-1" in text)
        assertTrue("~/files" in text)
        log.redact = false
        log.info("a", "h", "name" to "Somebody Invented")
        assertTrue("Somebody Invented" in log.text())
        // Switching it on again takes the private lines away.
        log.redact = true
        assertFalse("Somebody" in log.text())
    }

    /** The test that must never go: invented secrets through the real ways, with and without redaction. */
    @Test
    fun secretsNeverReachTheLog() {
        // Put together here: a secret scanner would take a finished one for a leak, in every app that copies this file.
        val secrets = listOf(
            listOf("hunter2", "-Invented+pw").joinToString(""),
            "gh" + "p_" + "Invented" + "a".repeat(28),
            listOf("s3cr3t/", "Invented=key").joinToString(""),
        )
        val forms = secrets.flatMap {
            listOf(it, Base64.getEncoder().encodeToString(it.toByteArray()), URLEncoder.encode(it, "UTF-8"))
        }
        for (redact in listOf(true, false)) {
            val log = log()
            log.redact = redact
            log.clear()
            for (secret in forms) {
                log.info("a", "field", "password" to secret, "token" to secret, "api_key" to secret)
                log.info("a", "text", "result" to "password=$secret next")
                log.info("a", "json", "result" to "{\"token\": \"$secret\"}")
                log.info("a", "header", "result" to "Authorization: Bearer $secret")
                log.info("a", "url", "result" to "https://somebody:$secret@host.invalid/p?access_key=$secret")
                log.warn("a", "thrown", error = RuntimeException("secret: $secret", IllegalStateException("pwd=$secret")))
                log.debug("a", "ring", "result" to "session_id=$secret")
                log.error("a", "failed", "cookie" to secret)
                log.flush()
            }
            log.info("a", "bare", "result" to secrets[1])
            val text = log.text()
            assertTrue("***" in text)
            for (secret in forms) assertFalse("redact=$redact: $secret", secret in text)
        }
    }
}
