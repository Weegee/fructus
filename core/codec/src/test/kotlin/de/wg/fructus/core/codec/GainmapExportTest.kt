// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GainmapExportTest {
    @Test
    fun onlyJpegWithKeepHdrWritesTheGainmap() {
        for (format in ImageFormat.entries) {
            assertEquals(format == ImageFormat.JPEG, Codec.writesGainmap(format, hasGainmap = true, keepHdr = true))
            assertEquals(false, Codec.writesGainmap(format, hasGainmap = true, keepHdr = false))
            assertEquals(false, Codec.writesGainmap(format, hasGainmap = false, keepHdr = true))
        }
    }

    @Test
    fun heifSourcesExportAsJpegAndKeepTheirGainmap() {
        val spec = EncodeSpec.forExport(ImageFormat.HEIF, ExportQuality.Optimal)
        assertEquals(true, Codec.writesGainmap(spec.format, hasGainmap = true, keepHdr = true))
    }

    @Test
    fun gainmapXmpIsNotCopied() {
        assertNull(Codec.xmpToKeep("<x:xmpmeta><rdf:Description hdrgm:Version=\"1.0\"/></x:xmpmeta>".toByteArray()))
        val plain = "<x:xmpmeta><rdf:Description dc:title=\"x\"/></x:xmpmeta>".toByteArray()
        assertArrayEquals(plain, Codec.xmpToKeep(plain))
    }
}
