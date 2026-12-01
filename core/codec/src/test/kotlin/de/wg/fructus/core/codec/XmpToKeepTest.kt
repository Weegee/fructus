// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Remove location" covers the place in XMP as well as in EXIF. */
class XmpToKeepTest {
    private val withGps =
        """<x:xmpmeta><rdf:Description exif:GPSLatitude="52,31.2N" exif:GPSLongitude="13,24.6E"/></x:xmpmeta>""".toByteArray()
    private val withoutGps = """<x:xmpmeta><rdf:Description dc:title="x"/></x:xmpmeta>""".toByteArray()

    @Test
    fun removeLocationDropsAPacketThatNamesGps() {
        assertNull(Codec.xmpToKeep(withGps, removeLocation = true))
    }

    @Test
    fun aPacketWithGpsStaysWhenTheLocationIsKept() {
        assertArrayEquals(withGps, Codec.xmpToKeep(withGps, removeLocation = false))
    }

    @Test
    fun aPacketWithoutGpsStaysWhenTheLocationIsRemoved() {
        assertArrayEquals(withoutGps, Codec.xmpToKeep(withoutGps, removeLocation = true))
    }
}
