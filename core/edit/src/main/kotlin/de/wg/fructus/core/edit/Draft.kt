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
    /** The source URI and what is known about it; null for drafts written before version 2. */
    val source: SourceRef? = null,
    /**
     * Identifies the session: a new one starts with each opened image. A second Fructus window
     * (opened from another app) must not overwrite a newer session ([DraftStore.save]).
     */
    val session: String = "",
) {
    fun toJson(): String = Json.write(
        mapOf(
            "version" to VERSION,
            "source" to buildMap {
                put("name", sourceName)
                put("mime", mimeType)
                source?.let {
                    put("uri", it.uri)
                    put("kind", it.kind.key)
                    put("screenshot", it.screenshot)
                    put("persisted", it.persisted)
                }
            },
            "saved_at" to savedAt,
            "session" to session,
            "present" to stateMap(history.present),
            "past" to history.past.map(::stateMap),
            "future" to history.future.map(::stateMap),
        ),
    )

    companion object {
        /** Bump when the meaning of a field changes; [fromJson] refuses newer versions. */
        const val VERSION = 2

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
                session = root["session"] as? String ?: "",
                source = (source["uri"] as? String)?.let { uri ->
                    SourceRef(
                        uri = uri,
                        kind = SourceKind.ofKey(source["kind"] as? String),
                        screenshot = source["screenshot"] == true,
                        persisted = source["persisted"] == true,
                    )
                },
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
