// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.app.ActivityManager
import android.content.Context

/** What the phone can give right now; the export checks it before it decodes a large photo (T-MEM-1). */
object MemoryInfo {
    /**
     * Memory the system reports as available, in bytes, minus its low-memory threshold; null when the system
     * does not say. Cached apps count as available, because Android ends them before it refuses an allocation.
     */
    fun availableBytes(context: Context): Long? = try {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        (info.availMem - info.threshold).takeIf { info.totalMem > 0 }
    } catch (e: RuntimeException) {
        null
    }
}
