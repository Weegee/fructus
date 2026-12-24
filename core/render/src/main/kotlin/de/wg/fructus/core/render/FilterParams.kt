// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/**
 * The filter of PLAN 6.2 step 10: the key of a look or of the body filter and its strength. A null [key] or a
 * [strength] of 0 runs no pass and leaves the image exact. The keys are stable (drafts store them); the display
 * names live in the app's `strings.xml`, never here.
 */
data class FilterParams(val key: String? = null, val strength: Int = 100) {
    /** True when the filter changes the image: a known [key] and a strength above 0. */
    val isActive: Boolean get() = key != null && strength > 0
}

/** The filters in the order of the strip, the number in each file under `shader/looks` (a test keeps both in step). */
object FilterKeys {
    val ALL: List<String> = listOf(
        "athletic", "bright", "strong", "sunny", "cold", "moody", "analog", "matte",
        "airy", "rosy", "gritty", "nostalgic", "retro", "classic", "dark",
    )

    /**
     * The filters that compute light and colour for each photo ([FilterModel]). They do Auto's work, so they take
     * the place of what Auto set instead of adding to it.
     */
    val COMPUTED: Set<String> = setOf("athletic", "bright")
}
