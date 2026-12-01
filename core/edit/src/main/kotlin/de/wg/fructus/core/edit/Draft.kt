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
        /**
         * Bump when the meaning of a field changes; [fromJson] refuses newer versions. Version 3 added the
         * optional `filter` node of a state; versions 1 and 2 still load, with no filter.
         */
        const val VERSION = 3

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

        private fun stateMap(s: EditState): Map<String, Any?> = buildMap {
            put("auto", s.auto)
            put("values", Adjustment.entries.filter { s[it] != 0 }.associate { it.key to s[it] })
            if (!s.crop.isDefault) put("crop", cropMap(s.crop))
            s.filter?.let { put("filter", mapOf("key" to it, "strength" to s.filterStrength)) }
        }

        private fun cropMap(c: Crop): Map<String, Any?> = buildMap {
            put("turns", c.quarterTurns)
            put("mirror", c.mirror)
            put("angle", c.angleTenths)
            put("aspect", c.aspect.key)
            c.landscape?.let { put("landscape", it) }
            put("rect", listOf(c.centerX, c.centerY, c.width, c.height))
        }

        /** Reads a crop written by [cropMap]; an unreadable one falls back to no crop. */
        private fun crop(node: Any?): Crop {
            val m = node as? Map<*, *> ?: return Crop()
            val rect = (m["rect"] as? List<*>)?.map { (it as? Long)?.toInt() }
            if (rect == null || rect.size != 4 || rect.any { it == null }) return Crop()
            return runCatching {
                Crop(
                    quarterTurns = (m["turns"] as? Long)?.toInt() ?: 0,
                    mirror = m["mirror"] == true,
                    angleTenths = (m["angle"] as? Long)?.toInt() ?: 0,
                    aspect = AspectRatio.ofKey(m["aspect"] as? String) ?: AspectRatio.FREE,
                    landscape = m["landscape"] as? Boolean,
                    centerX = rect[0]!!, centerY = rect[1]!!, width = rect[2]!!, height = rect[3]!!,
                )
            }.getOrDefault(Crop())
        }

        /** Reads a filter written by [stateMap]; an unreadable node falls back to none, an unknown key stays. */
        private fun filter(s: EditState, node: Any?): EditState {
            val m = node as? Map<*, *> ?: return s
            val key = (m["key"] as? String)?.takeIf { it.isNotEmpty() } ?: return s
            val strength = (m["strength"] as? Long)?.toInt() ?: EditState.FILTER_FULL
            return s.withFilter(key, strength)
        }

        private fun state(node: Any?): EditState {
            val m = node as? Map<*, *> ?: throw IllegalArgumentException("state is not an object")
            // "auto" of older drafts is ignored: the switch is gone and it never changed the picture.
            var s = EditState.DEFAULT.withCrop(crop(m["crop"]))
            for ((k, v) in (m["values"] as? Map<*, *>).orEmpty()) {
                val tool = Adjustment.ofKey(k as String) ?: continue // tool from a newer build
                s = s.with(tool, (v as? Long ?: throw IllegalArgumentException("value of $k")).toInt())
            }
            return filter(s, m["filter"])
        }
    }
}
