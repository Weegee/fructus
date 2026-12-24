// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/**
 * What the live preview keeps between two renders: the texture each pass produced, with the key of its
 * inputs. A pass whose key is unchanged is not drawn again, so a slider that acts late in the chain only
 * runs the passes from its stage on. The cache holds names and sizes only; the renderer frees the textures
 * of what [take], [makeRoom], [retainOnly] and [clear] hand back.
 *
 * What is worth its place in [budgetBytes] is decided by [planChain], not here.
 */
internal class PassCache(private val budgetBytes: Long) {
    class Entry(val key: Long, val texture: Int, val bytes: Long)

    private val entries = LinkedHashMap<String, Entry>()
    private val owned = HashSet<Int>()

    var usedBytes: Long = 0
        private set

    /** The entry of [name] when it was made from the inputs named by [key]. */
    fun hit(name: String, key: Long): Entry? = entries[name]?.takeIf { it.key == key }

    /** The entry of [name] whatever it was made from: for a draft render that takes a guide as it is. */
    fun peek(name: String): Entry? = entries[name]

    /** Whether the cache holds [texture]; the renderer must not free it then. */
    fun owns(texture: Int): Boolean = texture in owned

    /** Removes the entry of [name] and hands it back, to be freed or replaced. */
    fun take(name: String): Entry? = entries.remove(name)?.also { forget(it) }

    /**
     * Keeps [entry] as the result of [name] when it fits into the budget, or always with [force]; a
     * previous entry of that name must have been [take]n. Returns whether the cache owns the texture now.
     */
    fun offer(name: String, entry: Entry, force: Boolean = false): Boolean {
        check(name !in entries) { "$name is cached already" }
        if (!force && usedBytes + entry.bytes > budgetBytes) return false
        entries[name] = entry
        owned += entry.texture
        usedBytes += entry.bytes
        return true
    }

    /**
     * Removes entries named in [candidates], in that order, until [bytes] more fit into the budget, and returns them.
     * Removes nothing when that cannot be reached.
     */
    fun makeRoom(bytes: Long, candidates: List<String>): List<Entry> {
        var missing = usedBytes + bytes - budgetBytes
        val gone = ArrayList<String>()
        for (name in candidates) {
            if (missing <= 0) break
            missing -= (entries[name] ?: continue).bytes
            gone += name
        }
        return if (missing > 0) emptyList() else gone.mapNotNull { take(it) }
    }

    /** Drops every entry whose name is not in [names] (a stage that was switched off) and returns them. */
    fun retainOnly(names: Set<String>): List<Entry> {
        val gone = entries.keys.filter { it !in names }
        return gone.mapNotNull { take(it) }
    }

    /** Drops everything and returns it. */
    fun clear(): List<Entry> = entries.keys.toList().mapNotNull { take(it) }

    private fun forget(e: Entry) {
        owned -= e.texture
        usedBytes -= e.bytes
    }
}

/**
 * The texture of [name] for [key]: the cached one when the key is unchanged (then [onReuse] runs), else a new one
 * from [draw] that is offered to the cache. The stale entry of that name is handed to [free] first, since a name
 * holds one entry. With [force] the new entry stays although the budget is used up (a source texture, an
 * accumulator: what every later render needs). A texture the cache refused stays the caller's to free.
 */
internal fun PassCache.reuseOrDraw(
    name: String, key: Long, force: Boolean = false,
    free: (Int) -> Unit, bytesOf: (Int) -> Long, onReuse: () -> Unit = {}, draw: () -> Int,
): Int {
    hit(name, key)?.let { onReuse(); return it.texture }
    take(name)?.let { free(it.texture) }
    val texture = draw()
    offer(name, PassCache.Entry(key, texture, bytesOf(texture)), force)
    return texture
}

/**
 * The seed of the key of a pass: its name, program, size and, in sampler order, what it reads together with the key
 * of that input in [keys]. Null when one input has no key (it was not cached, so this pass cannot be either).
 * The caller mixes the pass's uniforms into the result.
 */
internal fun passSeed(name: String, program: Int, w: Int, h: Int, reads: Map<String, String>, keys: Map<String, Long>): KeyHash? {
    val seed = KeyHash().mix(name).mix(program).mix(w).mix(h)
    for ((sampler, input) in reads) seed.mix(sampler).mix(keys[input] ?: return null)
    return seed
}

/**
 * What one live render of a chain has to do: [draw] says for each pass whether it runs, [reused] are the passes
 * whose cached result is read, [steady] the passes worth keeping before all others.
 */
internal class ChainPlan(
    private val names: List<String>, reads: List<Collection<String>>, private val goals: Set<String>,
    val draw: List<Boolean>, val reused: Set<String>, val steady: Set<String>,
) {
    /** The place of the last drawn pass that reads each result. */
    val lastRead: Map<String, Int> = buildMap {
        reads.forEachIndexed { i, read -> if (draw[i]) read.forEach { put(it, i) } }
    }

    /**
     * The results that may leave the cache for a steady one once pass [i] is drawn: nothing that this render still
     * reads. A reused result is among them after its last read, as the steady one takes its place in the next render.
     * The results next to the change come first: they are quickly drawn again from the ones before them.
     */
    fun spareAfter(i: Int): List<String> =
        names.filter { it !in steady && it !in goals && (lastRead[it] ?: -1) <= i }.reversed()
}

/**
 * Plans a chain backwards from its [goals]: a pass runs only when somebody needs its result and [cached] does not
 * have it. [names] are the passes in chain order, [reads] the inputs of each; an input that is no pass of this chain
 * (the source, a guide) is there already.
 *
 * While a slider moves, the same passes change on every step ([changed], against the render before). What they read
 * from passes that did not change is [ChainPlan.steady]: with those results kept, the next step draws the changed
 * passes and nothing else, however long the chain before them is.
 */
internal fun planChain(
    names: List<String>, reads: List<Collection<String>>, goals: Set<String>, cached: (Int) -> Boolean, changed: (Int) -> Boolean,
): ChainPlan {
    val index = names.withIndex().associate { (i, name) -> name to i }
    val wanted = names.filterTo(HashSet()) { it in goals }
    val draw = MutableList(names.size) { false }
    val reused = LinkedHashSet<String>()
    val steady = LinkedHashSet<String>()
    for (i in names.indices.reversed()) {
        if (names[i] !in wanted) continue
        if (cached(i)) {
            reused += names[i]
            continue
        }
        draw[i] = true
        for (input in reads[i]) {
            val from = index[input] ?: continue
            wanted += input
            if (changed(i) && !changed(from)) steady += input
        }
    }
    return ChainPlan(names, reads, goals, draw, reused, steady)
}

/** The key of the source texture of one region: the pixels (by [identity]) and the rectangle read from them. */
internal fun regionKey(identity: Long, region: PixelRect): Long =
    KeyHash().mix(identity).mix(region.left).mix(region.top).mix(region.width).mix(region.height).value

/**
 * The key of the summed analysis image: the pixels, the analysis size, the chunk size and the uniform key of each
 * chunk pass ([passKeys], name to key, in chain order).
 */
internal fun accumulatorKey(identity: Long, width: Int, height: Int, chunk: Int, passKeys: List<Pair<String, Long>>): Long {
    val seed = KeyHash().mix(identity).mix(width).mix(height).mix(chunk)
    for ((name, key) in passKeys) seed.mix(name).mix(key)
    return seed.value
}

/** The cache name of the uploaded source chunk at ([x], [y]) of the analysis. */
internal fun chunkName(x: Int, y: Int): String = "an:src:${x}_$y"

/** 64-bit mixing for the key of a pass: its inputs and the values of the uniforms it reads. */
internal class KeyHash(seed: Long = -3750763034362895579L) {
    var value: Long = seed
        private set

    fun mix(v: Long): KeyHash {
        value = (value xor v) * 0x100000001b3L
        value = value xor (value ushr 29)
        return this
    }

    fun mix(v: Int) = mix(v.toLong())
    fun mix(v: Float) = mix(v.toRawBits().toLong())
    fun mix(v: String) = mix(v.hashCode().toLong())
    fun mix(v: FloatArray, count: Int = v.size): KeyHash {
        mix(count)
        for (i in 0 until count) mix(v[i])
        return this
    }
}
