// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.app.Application
import android.os.SystemClock
import de.wg.debuglog.DebugLog
import de.wg.debuglog.DebugLogAndroid
import java.io.File

/** The debug log of this process; writes nothing until [FructusApplication] has started it. */
object Debug {
    @Volatile
    var log = DebugLog(directory = { null })

    /**
     * Fields that never hold private data: names from this code, figures and states. No file name, folder or address
     * of a photo, not even in one of these.
     */
    val FIELDS = setOf(
        "dur_ms", "result", "via", "failure", "format", "action", "restored", "width", "height", "write", "level",
        "quality", "remove_location", "own_folder",
    )
}

private const val SHARED_LOG_MS = 24L * 60 * 60 * 1000

/** The name of the debug log in the share sheet. */
const val SHARED_LOG_NAME = "fructus-debug.jsonl"

/** The copy of the debug log that sharing leaves in the share folder. */
fun sharedDebugLog(cacheDir: File) = File(File(cacheDir, "share"), SHARED_LOG_NAME)

fun dropOldSharedDebugLog(cacheDir: File, now: Long = System.currentTimeMillis()) {
    val copy = sharedDebugLog(cacheDir)
    if (copy.isFile && now - copy.lastModified() > SHARED_LOG_MS) copy.delete()
}

/** Starts the debug log before anything else runs. */
class FructusApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val started = SystemClock.elapsedRealtime()
        Debug.log = DebugLogAndroid.create(this, Debug.FIELDS)
        DebugLogAndroid.start(this, Debug.log)
        dropOldSharedDebugLog(cacheDir)
        Debug.log.info("app", "app.start", "dur_ms" to SystemClock.elapsedRealtime() - started)
    }
}
