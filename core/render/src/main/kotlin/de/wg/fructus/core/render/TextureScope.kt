// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/**
 * Which textures one render made and has not freed yet. When the render fails half way, whatever it still holds
 * would stay on the GPU for good (the paths that free a texture after its last read never run), so [guard]
 * frees the rest before the error goes on. Bookkeeping only, so it runs as a JVM test; the renderer does the freeing.
 */
internal class TextureScope {
    private val open = LinkedHashSet<Int>()

    /** [texture] was made (or taken back from the pool) in this scope. */
    fun opened(texture: Int) {
        open += texture
    }

    /** [texture] was freed, pooled or handed to the cache: it is no longer this scope's to clean up. */
    fun closed(texture: Int) {
        open -= texture
    }

    /** What is still open. */
    val size: Int get() = open.size

    /**
     * Runs [block]; when it throws, hands every texture still open to [free] (each one, even if freeing one
     * throws) and rethrows the original error.
     */
    fun <T> guard(free: (Int) -> Unit, block: () -> T): T {
        try {
            return block()
        } catch (e: Throwable) {
            for (texture in open.toList()) {
                open -= texture
                try {
                    free(texture)
                } catch (suppressed: Throwable) {
                    e.addSuppressed(suppressed)
                }
            }
            throw e
        }
    }
}
