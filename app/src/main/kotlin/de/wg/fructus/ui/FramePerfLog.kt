// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.FrameMetrics
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import java.util.Locale

/** Log tag of the timings of the preview and of the screen; read with `adb logcat -s FructusPerf`. */
const val PERF_TAG = "FructusPerf"

/** A line for [PERF_TAG]: numbers with a decimal point in every language, as tools/measure-phone.py reads them. */
fun perfLine(format: String, vararg args: Any): String = String.format(Locale.ROOT, format, *args)

/**
 * Whether the timings go to the log: always in a debuggable build, in a release build only after
 * `adb shell setprop log.tag.FructusPerf DEBUG` (read when the editor opens).
 */
fun perfLogEnabled(context: Context): Boolean =
    context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 || Log.isLoggable(PERF_TAG, Log.DEBUG)

/**
 * While it is in the composition, logs the frame times of the window once a second under [PERF_TAG]: the number
 * of frames, the median and the 90th percentile of the time the app needed per frame (FrameMetrics TOTAL_DURATION)
 * and how many took longer than one refresh period. It watches only; a second without frames logs nothing.
 */
@Composable
fun FramePerfLog() {
    val view = LocalView.current
    val enabled = remember(view) { perfLogEnabled(view.context) }
    if (!enabled) return
    DisposableEffect(view) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.window
        if (window == null) return@DisposableEffect onDispose {}
        val handler = Handler(Looper.getMainLooper())
        val durations = ArrayList<Long>()
        var since = System.nanoTime()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            durations += metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val now = System.nanoTime()
            if (now - since >= 1_000_000_000L) {
                val period = 1e9 / (view.display?.refreshRate ?: 60f)
                val sorted = durations.sorted()
                Log.d(
                    PERF_TAG,
                    perfLine(
                        "frames=%d median=%.1f ms p90=%.1f ms janky=%d (over %.1f ms)",
                        sorted.size, sorted[sorted.size / 2] / 1e6, sorted[sorted.size * 9 / 10] / 1e6,
                        sorted.count { it > period }, period / 1e6,
                    ),
                )
                durations.clear()
                since = now
            }
        }
        // A window without a hardware renderer (a test) refuses; the log is a convenience, so that is no error.
        val added = runCatching { window.addOnFrameMetricsAvailableListener(listener, handler) }.isSuccess
        onDispose { if (added) runCatching { window.removeOnFrameMetricsAvailableListener(listener) } }
    }
}

/**
 * Asks the system for the high frame rate while the editor is on screen. Without a request an app that animates
 * little is held at the normal rate by the display's variable refresh (LTPO), and a slider drag or a turn then
 * starts at 60 Hz or less. The category lets the system pick the highest rate the display offers (120 Hz on the
 * Pixel 8 Pro); the touch boost stays on. The request ends when the editor leaves the composition.
 */
@Composable
fun HighFrameRate() {
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.requestedFrameRate
        view.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        onDispose { view.requestedFrameRate = before }
    }
}
