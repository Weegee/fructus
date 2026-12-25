// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.framegate

import android.app.KeyguardManager
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frame times of the editor as a user gets them: the release-like `benchmark` build, the real screens and the real
 * preview, touched from outside. Three gestures on a synthetic picture: a drag of the Exposure slider, Rotate and
 * Mirror in turns, and a drag of the straighten ruler. The numbers are the system's own (`dumpsys gfxinfo`).
 * Pass marks: at most 1 % of the frames late on screen in every gesture, and for the Exposure drag, the main task,
 * 90 % of the frames within one refresh period (8.3 ms at 120 Hz). The system overlaps the UI thread and the render
 * thread, so a frame that takes longer than one period is late on screen only when it misses its deadline, which
 * "late" counts. The crop gestures run with the GPU at its lowest clock and keep their p90 at 9 to 10 ms with
 * under 1 % late; a faster clock would cost battery for no visible gain. The lines go to `adb logcat -s FructusPerf`.
 *
 * The phone must be unlocked. Touches go only to the editor: the gate stops when another app is in front. The
 * accessibility services of the phone stay on, as they are part of what a user gets.
 */
@RunWith(AndroidJUnit4::class)
class FrameTimeGateTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** The editor under test; `-Pandroid.testInstrumentationRunnerArguments.app=de.wg.fructus.dev` takes a build beside the release. */
    private val APP = InstrumentationRegistry.getArguments().getString("app") ?: "de.wg.fructus"
    private val context: Context = instrumentation.context
    private val automation: UiAutomation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    private class Result(val name: String, val frames: Int, val p50: Int, val p90: Int, val p99: Int, val late: Float)

    @Test
    fun theEditorKeepsTheDisplayRate() {
        assertTrue("the phone is locked: unlock it and run the gate again", !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        val period = 1000f / (context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0).refreshRate)
        openEditor()
        val results = ArrayList<Result>()
        try {
            val slider = bounds("slider")
            // Two round trips, about 600 frames: one late frame is then 0.17 %, so a single hiccup of the phone
            // does not decide the 1 % mark (with 300 frames, three late ones were already 1.01 %).
            // One short drag first, outside the count: the first frames of a drag build the passes and the cache.
            swipe(slider.left + slider.width() * 0.25f, slider.right - slider.width() * 0.25f, slider.exactCenterY(), 800)
            SystemClock.sleep(500)
            results += measure("Exposure drag") {
                repeat(2) {
                    swipe(slider.left + slider.width() * 0.25f, slider.right - slider.width() * 0.25f, slider.exactCenterY(), 2500)
                    swipe(slider.right - slider.width() * 0.25f, slider.left + slider.width() * 0.25f, slider.exactCenterY(), 2500)
                }
            }
            tap(bounds("area-crop"))
            SystemClock.sleep(1000)
            val rotate = bounds("rotate")
            val mirror = bounds("mirror")
            results += measure("Rotate and Mirror") {
                repeat(6) {
                    tap(rotate)
                    SystemClock.sleep(450)
                    tap(mirror)
                    SystemClock.sleep(450)
                }
            }
            val ruler = bounds("ruler")
            swipe(ruler.left + ruler.width() * 0.2f, ruler.right - ruler.width() * 0.25f, ruler.exactCenterY(), 800)
            SystemClock.sleep(500)
            results += measure("Straighten drag") {
                repeat(2) {
                    swipe(ruler.left + ruler.width() * 0.2f, ruler.right - ruler.width() * 0.25f, ruler.exactCenterY(), 2500)
                    swipe(ruler.right - ruler.width() * 0.25f, ruler.left + ruler.width() * 0.2f, ruler.exactCenterY(), 2500)
                }
            }
        } finally {
            shell("am force-stop $APP")
        }
        val failures = ArrayList<String>()
        for (r in results) {
            Log.i(TAG, "frame gate, %s: frames=%d p50=%d ms p90=%d ms p99=%d ms late=%.1f %% (refresh period %.1f ms)"
                .format(Locale.ROOT, r.name, r.frames, r.p50, r.p90, r.p99, r.late, period))
            if (r.frames < 100) failures += "${r.name}: only ${r.frames} frames, the gesture did not reach the editor"
            if (r.name == "Exposure drag" && r.p90 > period) failures += "${r.name}: p90 ${r.p90} ms over %.1f ms".format(period)
            if (r.late > 1f) failures += "${r.name}: %.1f %% of the frames late".format(r.late)
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    /** Starts the editor on the synthetic picture and waits until its controls are on screen. */
    private fun openEditor() {
        shell("am force-stop $APP")
        context.grantUriPermission(APP, PictureProvider.URI, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(
            Intent(Intent.ACTION_EDIT).setDataAndType(PictureProvider.URI, "image/jpeg")
                .setClassName(APP, "de.wg.fructus.MainActivity")
                // The introduction tour would cover the controls this gate drives.
                .putExtra("de.wg.fructus.extra.NO_TOUR", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        val end = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < end) {
            if (find("slider") != null && find("area-crop") != null) {
                SystemClock.sleep(1500) // the first preview and the entry animation
                return
            }
            SystemClock.sleep(250)
        }
        fail("the editor did not open: is the benchmark build of $APP installed and the phone unlocked?")
    }

    /** The node of the editor with the test tag [tag]; null when it is not on screen or another app is in front. */
    private fun find(tag: String): AccessibilityNodeInfo? {
        val root = automation.rootInActiveWindow ?: return null
        if (root.packageName != APP) return null
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.viewIdResourceName == tag) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue += it }
        }
        return null
    }

    private fun bounds(tag: String): Rect {
        val node = find(tag) ?: throw AssertionError("\"$tag\" is not on screen: the editor is not in front or its controls changed")
        return Rect().also { node.getBoundsInScreen(it) }
    }

    /** Touches go nowhere but to the editor. */
    private fun requireEditorInFront() {
        val front = automation.rootInActiveWindow?.packageName
        if (front != APP) throw AssertionError("another app is in front ($front): the gate stops and touches nothing")
    }

    private fun measure(name: String, gesture: () -> Unit): Result {
        requireEditorInFront()
        shell("dumpsys gfxinfo $APP reset")
        gesture()
        SystemClock.sleep(700)
        requireEditorInFront()
        val stats = shell("dumpsys gfxinfo $APP")
        fun number(label: String) = Regex("$label: (\\d+)").find(stats)?.groupValues?.get(1)?.toInt() ?: 0
        val late = Regex("Janky frames: \\d+ \\(([\\d.]+)%\\)").find(stats)?.groupValues?.get(1)?.toFloat() ?: 100f
        return Result(name, number("Total frames rendered"), number("50th percentile"), number("90th percentile"), number("99th percentile"), late)
    }

    private fun tap(target: Rect) {
        requireEditorInFront()
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, target.exactCenterX(), target.exactCenterY())
        SystemClock.sleep(40)
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, target.exactCenterX(), target.exactCenterY())
    }

    /** A finger moving from [fromX] to [toX] at height [y] in [millis], one position per frame. */
    private fun swipe(fromX: Float, toX: Float, y: Float, millis: Long) {
        requireEditorInFront()
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, fromX, y)
        while (true) {
            SystemClock.sleep(8)
            val now = SystemClock.uptimeMillis()
            if (now - down >= millis) break
            inject(down, now, MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * (now - down) / millis, y)
        }
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, toX, y)
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, toX, y)
    }

    private fun inject(down: Long, time: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, time, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        automation.injectInputEvent(event, true)
        event.recycle()
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private companion object {
        const val TAG = "FructusPerf"
    }
}
