// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.record
import de.wg.fructus.probe.ProbeTestSupport.testContext
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/** P01: HEIC decodes with ImageDecoder and BitmapRegionDecoder. */
@RunWith(AndroidJUnit4::class)
class P01HeicTest {
    @Test
    fun measure() {
        try {
            val bytes = testContext.assets.open("probe/sample.heic").use { it.readBytes() }
            var mime: String? = null
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
                mime = info.mimeType
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val region = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size).decodeRegion(Rect(0, 0, 256, 192), null)
            val regionOk = region != null && region.width == 256 && region.height == 192
            val detail = mapOf("mime" to mime, "width" to bitmap.width, "height" to bitmap.height, "region_ok" to regionOk)
            val ok = bitmap.width == 512 && bitmap.height == 384 && regionOk
            record("P01", if (ok) Outcome.VERIFIED else Outcome.REFUTED, detail)
        } catch (e: Throwable) {
            record("P01", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }
}
