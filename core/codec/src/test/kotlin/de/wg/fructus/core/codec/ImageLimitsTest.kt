// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ImageLimitsTest {
    private val gib = 1L shl 30

    @Test
    fun fiftyMegapixelsNeedAboutHalfAGigabyte() {
        val needed = ImageLimits.exportPeakBytes(8160, 6120)
        assertTrue("$needed", needed in (400L shl 20)..(700L shl 20))
    }

    @Test
    fun fiftyMegapixelsFitIntoTwoGigabytesFree() {
        ImageLimits.requireExportFits(8160, 6120, 2 * gib)
    }

    @Test
    fun fiftyMegapixelsDoNotFitIntoSixHundredMegabytesFree() {
        try {
            ImageLimits.requireExportFits(8160, 6120, 600L shl 20)
            fail("expected ImageTooLargeException")
        } catch (e: ImageTooLargeException) {
            assertEquals(49, e.megapixels)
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
