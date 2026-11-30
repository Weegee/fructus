// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportSettingsTest {
    @Test
    fun optimalIsLosslessForPngAndWebp() {
        for (f in listOf(ImageFormat.PNG, ImageFormat.WEBP)) {
            val spec = EncodeSpec.forExport(f, ExportQuality.Optimal)
            assertEquals(f, spec.format)
            assertTrue(spec.lossless)
        }
    }

    @Test
    fun optimalJpegIs444AtTheBenchmarkQuality() {
        for (f in listOf(ImageFormat.JPEG, ImageFormat.HEIF)) {
            val spec = EncodeSpec.forExport(f, ExportQuality.Optimal)
            assertEquals(ImageFormat.JPEG, spec.format)
            assertFalse(spec.lossless)
            assertTrue(spec.chroma444)
            assertTrue(spec.progressive)
            assertEquals(EncodeSpec.OPTIMAL_JPEG_QUALITY, spec.quality)
        }
    }

    @Test
    fun smallerUses420BelowTheThreshold() {
        val high = EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Smaller(EncodeSpec.CHROMA_444_MIN_QUALITY))
        val mid = EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Smaller(EncodeSpec.CHROMA_444_MIN_QUALITY - 1))
        assertTrue(high.chroma444)
        assertFalse(mid.chroma444)
        assertFalse(EncodeSpec.forExport(ImageFormat.WEBP, ExportQuality.Smaller(70)).lossless)
        assertTrue(EncodeSpec.forExport(ImageFormat.PNG, ExportQuality.Smaller(70)).lossless)
    }

    @Test(expected = IllegalArgumentException::class)
    fun smallerRejectsValuesOutsideTheRange() {
        ExportQuality.Smaller(0)
    }
}
