// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The numbers of the filter passes (PLAN 6.2 step 10) for a source of one size. [look] runs `look.frag`, [gym] the
 * passes named `gym_*` in `chain.json`; at most one is set. [margin] is the number of texels the passes read
 * around a tile before the geometry. [groups] holds the uniforms per group named in `chain.json` (`look`,
 * `gym_noise`, `gym_local`, `gym_sharpen`, `gym_finish`, `guide_gym`): `Float`, `Int` or a `FloatArray` (2 and 3
 * floats are a `vec2` and a `vec3`, more a float array).
 */
class FilterUniforms(
    val look: Boolean,
    val gym: Boolean,
    val margin: Int,
    val groups: Map<String, Map<String, Any>>,
) {
    companion object {
        val NONE = FilterUniforms(look = false, gym = false, margin = 0, groups = emptyMap())
    }
}

/**
 * Filter key and strength to shader numbers, from the files `shader/looks/KEY.json` (one per look, and
 * `athletic.json` for the body filter). A file of the kind `model` only computes sliders ([FilterModel]) and runs no pass. `bench/filtermap.py` is the Python twin; both read the same files, and the
 * reference images tie them together. [read] returns the text of a file under `shader/` or null when there is none.
 * [noiseMargin] is the margin of the wavelet denoise in `sliders.json` (the body filter runs it).
 */
class FilterCatalog(private val read: (String) -> String?, private val noiseMargin: Int) {
    private val cache = HashMap<String, Map<*, *>?>()

    private fun file(key: String): Map<*, *>? = cache.getOrPut(key) {
        if (!KEY.matches(key)) null else read("looks/$key.json")?.let { MiniJson.parse(it) as Map<*, *> }
    }

    /** The numbers for [params] on a source of [source] pixels, whose analysis image is [analysis]. */
    fun uniforms(params: FilterParams, source: PixelSize, analysis: PixelSize): FilterUniforms {
        val key = params.key
        if (key == null || params.strength <= 0) return FilterUniforms.NONE
        val data = file(key) ?: return FilterUniforms.NONE
        val t = params.strength.coerceAtMost(100) / 100.0
        return when (data["kind"]) {
            "gym" -> gym(data["params"] as Map<*, *>, t, source, analysis)
            "model" -> FilterUniforms.NONE
            else -> look(data, t, source)
        }
    }

    private fun num(m: Map<*, *>, key: String) = (m[key] as? Number ?: error("filter file: no number $key")).toDouble()
    private fun list(m: Map<*, *>, key: String): List<Double> =
        (m[key] as? List<*> ?: error("filter file: no list $key")).map { (it as Number).toDouble() }

    private fun floats(v: List<Double>, size: Int? = null): FloatArray {
        if (size != null) require(v.size == size) { "filter file: expected $size numbers, got ${v.size}" }
        return FloatArray(v.size) { v[it].toFloat() }
    }

    private fun look(d: Map<*, *>, t: Double, source: PixelSize): FilterUniforms {
        val mixer = (d["mixer"] as List<*>).map { row -> floats((row as List<*>).map { (it as Number).toDouble() }, 3) }
        require(mixer.size == 3) { "filter file: mixer needs 3 rows" }
        val scale = max(source.width, source.height) / GRAIN_REFERENCE_EDGE
        val group = mapOf<String, Any>(
            "u_mix0" to mixer[0], "u_mix1" to mixer[1], "u_mix2" to mixer[2],
            "u_tone" to floats(list(d, "tone"), TONE_NODES),
            "u_chromaL" to floats(list(d, "chroma_by_lightness"), 3),
            "u_sectorC" to floats(list(d, "sector_chroma"), SECTORS),
            "u_sectorH" to floats(list(d, "sector_hue"), SECTORS),
            "u_wb" to floats(list(d, "white_balance"), 2),
            "u_shadowTint" to floats(list(d, "shadow_tint"), 2),
            "u_highlightTint" to floats(list(d, "highlight_tint"), 2),
            "u_fade" to num(d, "fade").toFloat(),
            "u_fadeColor" to floats(list(d, "fade_color"), 3),
            "u_grain" to num(d, "grain").toFloat(),
            "u_grainSize" to max(1.0, num(d, "grain_size") * scale).toFloat(),
            "u_vigA" to num(d, "vignette").toFloat(),
            "u_vigR0" to num(d, "vignette_r0").toFloat(),
            "u_vigR1" to num(d, "vignette_r1").toFloat(),
            "u_blend" to t.toFloat(),
        )
        return FilterUniforms(look = true, gym = false, margin = 0, groups = mapOf("look" to group))
    }

    private fun gym(p: Map<*, *>, t: Double, source: PixelSize, analysis: PixelSize): FilterUniforms {
        fun scaled(key: String, factor: Double) = floats(list(p, key).map { it * factor })
        val sigma = max(0.4, num(p, "sharpen_sigma_4032") * max(source.width, source.height) / SHARPEN_REFERENCE_EDGE)
        val guideSigma = num(p, "guide_sigma") * max(analysis.width, analysis.height) / sqrt(2.0)
        val edge = num(p, "guide_edge")
        val shadow = floats(list(p, "shadow_offset").map { t * it / 255.0 })
        val gain = floats(list(p, "local_gain").map { 1.0 + t * it })
        return FilterUniforms(
            look = false, gym = true,
            margin = noiseMargin + ceil(3.0 * sigma).toInt() + 1,
            groups = mapOf(
                "gym_noise" to mapOf("u_k" to floatArrayOf((num(p, "denoise") * t).toFloat(), 0f, 0f)),
                "gym_local" to mapOf("u_A" to shadow, "u_K" to gain, "u_detailCap" to 0f),
                "gym_sharpen" to mapOf(
                    "u_amount" to (num(p, "sharpen_amount") * t).toFloat(), "u_limit" to (num(p, "sharpen_limit") / 255.0).toFloat(),
                    "u_sigma" to sigma.toFloat(), "u_threshold" to (num(p, "sharpen_threshold") / 255.0).toFloat(),
                ),
                "gym_finish" to mapOf(
                    "u_localShare" to num(p, "local_share").toFloat(), "u_skinKeep" to num(p, "skin_keep").toFloat(),
                    "u_flushKeep" to num(p, "flush_keep").toFloat(), "u_skinHue" to num(p, "skin_hue").toFloat(),
                    "u_skinWarm" to (num(p, "skin_warm") * t).toFloat(), "u_warmTarget" to num(p, "skin_target").toFloat(),
                    "u_warmRamp" to floats(list(p, "skin_ramp"), 2), "u_hueMax" to num(p, "skin_hue_max").toFloat(),
                    "u_skinDark" to (num(p, "skin_dark") * t).toFloat(),
                    "u_skinChroma" to (1.0 + (num(p, "skin_chroma") - 1.0) * t).toFloat(),
                    "u_darkChroma" to (1.0 + (num(p, "dark_chroma") - 1.0) * t).toFloat(),
                    "u_chromaGain" to (1.0 + (num(p, "chroma") - 1.0) * t).toFloat(),
                    "u_shadowTint" to scaled("shadow_tint", t), "u_highlightTint" to scaled("highlight_tint", t),
                    "u_vigA" to (num(p, "vignette") * t).toFloat(), "u_vigR0" to num(p, "vignette_r0").toFloat(),
                    "u_vigR1" to num(p, "vignette_r1").toFloat(),
                ),
                "guide_gym" to mapOf(
                    "u_radius" to max(1, ceil(3.0 * guideSigma).toInt()), "u_sigma" to guideSigma.toFloat(),
                    "u_eps" to (edge * edge).toFloat(),
                ),
            ),
        )
    }

    private companion object {
        val KEY = Regex("[a-z]+")
        const val TONE_NODES = 33
        const val SECTORS = 12
        const val GRAIN_REFERENCE_EDGE = 4000.0
        const val SHARPEN_REFERENCE_EDGE = 4032.0
    }
}
