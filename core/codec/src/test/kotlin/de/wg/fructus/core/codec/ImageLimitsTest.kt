// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ImageLimitsTest {
    private val gib = 1L shl 30
    private val mib = 1L shl 20

    @Test
    fun fiftyMegapixelsOfJpegNeedAboutTwoThirdsOfAGigabyte() {
        val needed = ImageLimits.exportPeakBytes(8160, 6120, ImageFormat.JPEG)
        assertTrue("$needed", needed in (600L shl 20)..(750L shl 20))
    }

    @Test
    fun theEstimateCoversEveryPhaseOfEveryFormat() {
        val pixels = 8160L * 6120
        for (format in ImageFormat.entries) {
            val needed = ImageLimits.exportPeakBytes(8160, 6120, format)
            // Decoding a non-8-bit source, rendering, and the encode of the format: none may exceed the estimate.
            assertTrue("$format decode", needed >= pixels * 12)
            assertTrue("$format render", needed >= pixels * 8)
        }
        // The encode: the bitmap (4) comes on top of what the encoder holds; JPEG reads the bitmap without a copy,
        // WebP and PNG hold one more full-size image (4).
        assertTrue(ImageLimits.exportPeakBytes(8160, 6120, ImageFormat.JPEG) >= pixels * (4 + 6))
        assertTrue(ImageLimits.exportPeakBytes(8160, 6120, ImageFormat.WEBP) >= pixels * (4 + 4 + 8))
        assertTrue(ImageLimits.exportPeakBytes(8160, 6120, ImageFormat.PNG) >= pixels * (4 + 4 + 12))
    }

    @Test
    fun theWorstFormatIsCountedWithoutAFormat() {
        val worst = ImageFormat.entries.maxOf { ImageLimits.exportPeakBytes(4000, 3000, it) }
        assertEquals(worst, ImageLimits.exportPeakBytes(4000, 3000))
        assertTrue(ImageLimits.exportPeakBytes(4000, 3000, ImageFormat.PNG) > ImageLimits.exportPeakBytes(4000, 3000, ImageFormat.JPEG))
    }

    @Test
    fun heifIsEncodedAsJpeg() {
        assertEquals(
            ImageLimits.exportPeakBytes(4000, 3000, ImageFormat.JPEG),
            ImageLimits.exportPeakBytes(4000, 3000, ImageFormat.HEIF),
        )
    }

    @Test
    fun theEstimateGrowsWithThePixelCount() {
        val small = ImageLimits.exportPeakBytes(2000, 1500, ImageFormat.JPEG)
        val large = ImageLimits.exportPeakBytes(4000, 3000, ImageFormat.JPEG)
        assertTrue(large > small)
        // 4000 x 3000 has 9 MP more than 2000 x 1500, and decoding, the worst phase for JPEG, costs 12 bytes a pixel.
        assertEquals(9_000_000L * 12, large - small)
    }

    @Test
    fun fiftyMegapixelsFitIntoTwoGigabytesFree() {
        ImageLimits.requireExportFits(8160, 6120, 2 * gib)
        ImageLimits.requireExportFits(8160, 6120, 2 * gib, ImageFormat.JPEG)
    }

    @Test
    fun fiftyMegapixelsDoNotFitIntoSixHundredMegabytesFree() {
        try {
            ImageLimits.requireExportFits(8160, 6120, 600L * mib, ImageFormat.JPEG)
            fail("expected ImageTooLargeException")
        } catch (e: ImageTooLargeException) {
            assertEquals(49, e.megapixels)
            assertTrue(e.neededBytes > e.availableBytes - ImageLimits.RESERVE)
        }
    }

    @Test
    fun aPngNeedsMoreFreeMemoryThanAJpegOfTheSameSize() {
        // Free memory between the two estimates: the JPEG fits, the PNG repack does not.
        val between = (ImageLimits.exportPeakBytes(8160, 6120, ImageFormat.JPEG) + ImageLimits.exportPeakBytes(8160, 6120, ImageFormat.PNG)) / 2 +
            ImageLimits.RESERVE
        ImageLimits.requireExportFits(8160, 6120, between, ImageFormat.JPEG)
        try {
            ImageLimits.requireExportFits(8160, 6120, between, ImageFormat.PNG)
            fail("expected ImageTooLargeException")
        } catch (e: ImageTooLargeException) {
            assertTrue(e.neededBytes > e.availableBytes - ImageLimits.RESERVE)
        }
    }

    @Test
    fun morePixelsThanTheLimitFailEvenWithPlentyOfMemory() {
        assertTrue(ImageLimits.tooManyPixels(20_000, 7_000))
        assertFalse(ImageLimits.tooManyPixels(12_000, 9_999))
        try {
            ImageLimits.requireExportFits(20_000, 7_000, 64 * gib)
            fail("expected ImageTooLargeException")
        } catch (e: ImageTooLargeException) {
            assertEquals(0L, e.neededBytes)
        }
    }

    @Test
    fun withoutAMemoryFigureOnlyThePixelCountCounts() {
        ImageLimits.requireExportFits(8160, 6120, null)
    }

    @Test
    fun limitMatchesTheDecoderGuard() {
        assertEquals(Codec.MAX_PIXELS, ImageLimits.MAX_PIXELS)
    }
}
