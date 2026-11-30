// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Gainmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.cameraJpeg
import de.wg.fructus.probe.ProbeTestSupport.compress
import de.wg.fructus.probe.ProbeTestSupport.decode
import de.wg.fructus.probe.ProbeTestSupport.record
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** P03 to P05: gainmap of a camera Ultra HDR JPEG; after compress; after crop and scale. */
@RunWith(AndroidJUnit4::class)
class P03GainmapTest {
    @Test
    fun cameraGainmap() {
        try {
            val bytes = cameraJpeg()
            if (bytes == null) {
                record("P03", Outcome.BLOCKED, note = "no camera image on the phone")
                return
            }
            val bitmap = decode(bytes)
            val contents = bitmap.gainmap?.gainmapContents
            val detail = mapOf(
                "width" to bitmap.width,
                "height" to bitmap.height,
                "has_gainmap" to bitmap.hasGainmap(),
                "gainmap_width" to contents?.width,
                "gainmap_height" to contents?.height,
                "xmp_markers" to ImageFacts.xmpMarkers(bytes),
                "mpf" to ImageFacts.hasMpf(bytes),
            )
            record("P03", if (bitmap.hasGainmap()) Outcome.VERIFIED else Outcome.REFUTED, detail)
        } catch (e: Throwable) {
            record("P03", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }

    @Test
    fun compressKeepsGainmap() {
        try {
            val (source, bitmap) = sourceBitmap()
            val bytes = compress(bitmap, Bitmap.CompressFormat.JPEG, 95)
            val decoded = decode(bytes)
            val detail = mapOf(
                "source" to source,
                "decoded_has_gainmap" to decoded.hasGainmap(),
                "xmp_markers" to ImageFacts.xmpMarkers(bytes),
                "mpf" to ImageFacts.hasMpf(bytes),
            )
            record("P04", if (decoded.hasGainmap()) Outcome.VERIFIED else Outcome.REFUTED, detail)
        } catch (e: Throwable) {
            record("P04", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }

    @Test
    fun cropKeepsGainmap() {
        try {
            val (source, src) = sourceBitmap()
            val w = src.width
            val h = src.height
            val srcGainmapWidth = src.gainmap?.gainmapContents?.width ?: 0
            val crop = Bitmap.createBitmap(src, w / 4, h / 4, w / 2, h / 2)
            val scaled = Bitmap.createScaledBitmap(src, w / 2, h / 2, true)
            val cropGainmapWidth = crop.gainmap?.gainmapContents?.width
            val scaledGainmapWidth = scaled.gainmap?.gainmapContents?.width
            val half = srcGainmapWidth / 2
            val cropWidthOk = cropGainmapWidth != null && abs(cropGainmapWidth - half) <= 1
            val scaledWidthOk = scaledGainmapWidth != null && abs(scaledGainmapWidth - half) <= 1
            val afterCompress = decode(compress(crop, Bitmap.CompressFormat.JPEG, 95)).hasGainmap() &&
                decode(compress(scaled, Bitmap.CompressFormat.JPEG, 95)).hasGainmap()
            val detail = mapOf(
                "source" to source,
                "crop_has_gainmap" to crop.hasGainmap(),
                "crop_gainmap_width" to cropGainmapWidth,
                "scaled_has_gainmap" to scaled.hasGainmap(),
                "after_compress_has_gainmap" to afterCompress,
            )
            val ok = crop.hasGainmap() && scaled.hasGainmap() && cropWidthOk && scaledWidthOk && afterCompress
            record("P05", if (ok) Outcome.VERIFIED else Outcome.REFUTED, detail)
        } catch (e: Throwable) {
            record("P05", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }

    /** The camera image if it has a gainmap, else a synthetic 256 x 256 image with a 64 x 64 gainmap. */
    private fun sourceBitmap(): Pair<String, Bitmap> {
        val camera = cameraJpeg()?.let { decode(it) }
        if (camera != null && camera.hasGainmap()) return "camera" to camera
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(120, 140, 160))
        val contents = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        contents.eraseColor(Color.rgb(128, 128, 128))
        bitmap.gainmap = Gainmap(contents).apply {
            setRatioMax(4f, 4f, 4f)
            setDisplayRatioForFullHdr(4f)
        }
        return "synthetic" to bitmap
    }
}
