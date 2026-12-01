// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

    @Test
    fun oneArrayServesTilesOfDifferentSizes() {
        val shared = IntArray(4) { 42 }
        val big = intArrayOf(0x11223344, 0x55667788, 0x1a2b3c4d, 0x01020304)
        assertSame(shared, rgbaToArgb(argbToRgba(big), 4, shared))
        assertArrayEquals(big, shared)
        // A smaller edge tile next: the read buffer may be larger than the tile, only its pixels are taken.
        val edge = intArrayOf(0x7f0a0b0c, -1)
        val buffer = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder())
        buffer.put(argbToRgba(edge)).rewind()
        rgbaToArgb(buffer, 2, shared)
        assertArrayEquals(intArrayOf(0x7f0a0b0c, -1, 0x1a2b3c4d, 0x01020304), shared)
    }

    @Test(expected = IllegalArgumentException::class)
    fun anArrayThatIsTooSmallIsRefused() {
        rgbaToArgb(argbToRgba(intArrayOf(1, 2)), 2, IntArray(1))
    }
}
