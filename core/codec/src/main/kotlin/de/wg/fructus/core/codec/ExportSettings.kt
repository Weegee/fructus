// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

/** What the person picks in the export sheet. */
sealed interface ExportQuality {
    /** Default: lossless for PNG and WebP, visually lossless JPEG. */
    data object Optimal : ExportQuality

    /** Exactly the value of the quality slider, 1 to 100. */
    data class Level(val value: Int) : ExportQuality {
        init {
            require(value in 1..100) { "quality must be 1..100, was $value" }
        }
    }

    companion object {
        /** The preset "Smaller". */
        val SMALLER = Level(80)

        /**
         * What the slider means when it is set to [value] for a photo exported as [format], null when no photo is
         * open. Where [Optimal] stands on the slider (JPEG), that value is Optimal again. PNG and WebP are lossless
         * in Optimal, so there every value is its own.
         */
        fun ofSlider(value: Int, format: ImageFormat?): ExportQuality =
            if (value == EncodeSpec.OPTIMAL_JPEG_QUALITY && (format == null || format.exportFormat == ImageFormat.JPEG)) Optimal
            else Level(value)
    }
}

/** Encoder settings for one export. */
data class EncodeSpec(
    val format: ImageFormat,
    val lossless: Boolean,
    /** JPEG and lossy WebP: quality 1..100; lossless WebP: effort 0..100. */
    val quality: Int,
    val chroma444: Boolean = true,
    val progressive: Boolean = true,
    /** libwebp method 0..6. */
    val webpMethod: Int = 4,
) {
    companion object {
        /**
         * JPEG quality of the "Optimal" level for jpegli: the lowest quality at which at least
         * 90 % of the bench test images reach SSIMULACRA2 [OPTIMAL_TARGET]. Source:
         * docs/development/decisions/encoder.md.
         */
        const val OPTIMAL_JPEG_QUALITY: Int = 97

        /** SSIMULACRA2 score that counts as visually lossless. */
        const val OPTIMAL_TARGET: Double = 90.0

        /** Below this slider value JPEG uses 4:2:0 chroma subsampling. */
        const val CHROMA_444_MIN_QUALITY: Int = 85

        /** Settings for a source of [source] format with [quality]; the format follows the source. */
        fun forExport(source: ImageFormat, quality: ExportQuality): EncodeSpec {
            val format = source.exportFormat
            return when (quality) {
                ExportQuality.Optimal -> when (format) {
                    ImageFormat.JPEG -> EncodeSpec(format, lossless = false, quality = OPTIMAL_JPEG_QUALITY)
                    else -> EncodeSpec(format, lossless = true, quality = 75)
                }
                is ExportQuality.Level -> when (format) {
                    ImageFormat.JPEG -> EncodeSpec(
                        format,
                        lossless = false,
                        quality = quality.value,
                        chroma444 = quality.value >= CHROMA_444_MIN_QUALITY,
                    )
                    ImageFormat.WEBP -> EncodeSpec(format, lossless = false, quality = quality.value)
                    // PNG has no lossy mode; it stays lossless.
                    else -> EncodeSpec(format, lossless = true, quality = 75)
                }
            }
        }
    }
}
