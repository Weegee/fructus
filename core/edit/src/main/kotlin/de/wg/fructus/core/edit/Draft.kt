// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

/**
 * The last editing session (PLAN 6.9): which image, when it was saved and the whole history.
 * The pixels are not here; [DraftStore] keeps the copy of the source next to this record.
 */
data class Draft(
    /** File name the source app gave, for the start view. */
    val sourceName: String,
    /** MIME type of the source copy, for example `image/jpeg`. */
    val mimeType: String,
    /** Milliseconds since the epoch of the last change. */
    val savedAt: Long,
    val history: History = History(),
) {
    fun toJson(): String = Json.write(
        mapOf(
            "version" to VERSION,
            "source" to mapOf("name" to sourceName, "mime" to mimeType),
            "saved_at" to savedAt,
            "present" to stateMap(history.present),
            "past" to history.past.map(::stateMap),
            "future" to history.future.map(::stateMap),
        ),
    )

    companion object {
        /** Bump when the meaning of a field changes; [fromJson] refuses newer versions. */
        const val VERSION = 1

        /** Reads a draft written by [toJson]; throws [IllegalArgumentException] if it cannot. */
        fun fromJson(text: String): Draft {
            val root = Json.parse(text) as? Map<*, *> ?: throw IllegalArgumentException("not an object")
            val version = (root["version"] as? Long)?.toInt() ?: throw IllegalArgumentException("no version")
            require(version in 1..VERSION) { "draft version $version is newer than $VERSION" }
            val source = root["source"] as? Map<*, *> ?: throw IllegalArgumentException("no source")
            return Draft(
                sourceName = source["name"] as? String ?: "",
                mimeType = source["mime"] as? String ?: "",
                savedAt = root["saved_at"] as? Long ?: 0L,
                history = History(
                    present = state(root["present"]),
                    past = (root["past"] as? List<*>).orEmpty().map(::state).takeLast(History.LIMIT),
                    future = (root["future"] as? List<*>).orEmpty().map(::state),
                ),
            )
        }

        private fun stateMap(s: EditState): Map<String, Any?> = mapOf(
            "auto" to s.auto,
            "values" to Adjustment.entries.filter { s[it] != 0 }.associate { it.key to s[it] },
        )

        private fun state(node: Any?): EditState {
            val m = node as? Map<*, *> ?: throw IllegalArgumentException("state is not an object")
            var s = EditState.DEFAULT.withAuto(m["auto"] == true)
            for ((k, v) in (m["values"] as? Map<*, *>).orEmpty()) {
                val tool = Adjustment.ofKey(k as String) ?: continue // tool from a newer build
                s = s.with(tool, (v as? Long ?: throw IllegalArgumentException("value of $k")).toInt())
            }
            return s
        }
    }
}
