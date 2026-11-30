// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeTestSupport.target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A task sent to a ProbeActivity that is already in front must run (tools/probe.sh clip, recheck). */
@RunWith(AndroidJUnit4::class)
class ProbeActivityNewIntentTest {
    private fun count(point: String) = ProbeLog.lines(target).count { it.contains("\"point\":\"$point\"") }

    private fun waitForCount(point: String, expected: Int) {
        val deadline = System.currentTimeMillis() + 5000
        while (count(point) < expected && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertEquals(expected, count(point))
    }

    private fun taskIntent(context: Context, task: String) =
        Intent(context, ProbeActivity::class.java).putExtra("task", task)

    @Test
    fun clipTaskRunsInRunningActivity() {
        ActivityScenario.launch(ProbeActivity::class.java).use { s ->
            val before = count("P14-clip-set")
            s.onActivity { it.onNewIntent(taskIntent(it, "clip")) }
            waitForCount("P14-clip-set", before + 1)
            s.onActivity { assertEquals("clip", it.intent.getStringExtra("task")) }
        }
    }

    @Test
    fun recheckTaskRunsInRunningActivity() {
        ActivityScenario.launch(ProbeActivity::class.java).use { s ->
            val before = count("P09-recheck")
            s.onActivity { it.onNewIntent(taskIntent(it, "recheck")) }
            waitForCount("P09-recheck", before + 1)
            assertTrue(ProbeLog.lines(target).last().contains("P09-recheck"))
        }
    }
}
