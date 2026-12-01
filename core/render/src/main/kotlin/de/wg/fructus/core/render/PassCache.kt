// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/**
 * What the live preview keeps between two renders: the texture each pass produced, with the key of its
 * inputs. A pass whose key is unchanged is not drawn again, so a slider that acts late in the chain only
 * runs the passes from its stage on. The cache holds names and sizes only; the renderer frees the textures
 * of what [take], [retainOnly] and [clear] hand back.
 *
 * The passes are visited in chain order, so when the [budgetBytes] are used up the passes upstream are the
 * ones that stay: they are the ones every later change needs.
 */
internal class PassCache(private val budgetBytes: Long) {
    class Entry(val key: Long, val texture: Int, val bytes: Long)

    private val entries = LinkedHashMap<String, Entry>()
    private val owned = HashSet<Int>()

    var usedBytes: Long = 0
        private set

    /** The entry of [name] when it was made from the inputs named by [key]. */
    fun hit(name: String, key: Long): Entry? = entries[name]?.takeIf { it.key == key }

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
