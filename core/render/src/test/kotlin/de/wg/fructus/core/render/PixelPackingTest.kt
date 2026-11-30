// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PixelPackingTest {
    @Test
    fun argbSurvivesTheRoundTripThroughRgbaBytes() {
        val argb = intArrayOf(0x00000000, 0xff102030.toInt(), 0x80ff00aa.toInt(), -1)
        assertArrayEquals(argb, rgbaToArgb(argbToRgba(argb), argb.size))
    }

    @Test
    fun bytesAreInRgbaOrder() {
        val bytes = argbToRgba(intArrayOf(0x44112233))
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33, 0x44), ByteArray(4).also { bytes.get(it) })
    }
}
