// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

/** What the app does when Android asks for memory back (T-MEM-2, PLAN 6.8). */
enum class TrimAction {
    /** Filter tiles and the second export size: cheap to make again. */
    DROP_CACHES,

    /** Show the preview from a smaller copy of the photo. */
    SHRINK_PREVIEW,

    /** Write the draft now, before the process can be killed. */
    SAVE_DRAFT,

    /** Close the GL context and its textures; the next render makes them again. */
    RELEASE_GL,

    /** Let go of the decoded photo and the preview; they come back from the session copy when the app is shown again. */
    RELEASE_IMAGES,
}

/**
 * Maps the levels of `ComponentCallbacks2.onTrimMemory` to [TrimAction]s. The numbers are the documented
 * constants; Android deprecated most of the names, not the levels (`am send-trim-memory` still sends them).
 */
object TrimPlan {
    const val RUNNING_MODERATE = 5
    const val RUNNING_LOW = 10
    const val RUNNING_CRITICAL = 15
    const val UI_HIDDEN = 20
    const val BACKGROUND = 40
    const val MODERATE = 60
    const val COMPLETE = 80

    fun actionsFor(level: Int): Set<TrimAction> = buildSet {
        if (level >= RUNNING_LOW) add(TrimAction.DROP_CACHES)
        if (level >= RUNNING_CRITICAL && level < UI_HIDDEN) add(TrimAction.SHRINK_PREVIEW)
        if (level >= UI_HIDDEN) {
            add(TrimAction.SAVE_DRAFT)
            add(TrimAction.RELEASE_GL)
        }
        if (level >= BACKGROUND) add(TrimAction.RELEASE_IMAGES)
    }
}
