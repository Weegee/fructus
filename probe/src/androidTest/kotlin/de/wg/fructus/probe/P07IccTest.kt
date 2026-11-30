// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.compress
import de.wg.fructus.probe.ProbeTestSupport.decode
import de.wg.fructus.probe.ProbeTestSupport.record
import org.junit.Test
import org.junit.runner.RunWith

/** P07: platform encoders embed the ICC profile of a Display P3 bitmap in JPEG, PNG and WebP. */
@RunWith(AndroidJUnit4::class)
class P07IccTest {
    @Test
    fun measure() {
        try {
            val colorSpace = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888, true, colorSpace)
            bitmap.eraseColor(Color.pack(1f, 0f, 0f, 1f, colorSpace))
            val formats = listOf(
                Triple("jpeg", Bitmap.CompressFormat.JPEG, 95),
                Triple("png", Bitmap.CompressFormat.PNG, 100),
                Triple("webp", Bitmap.CompressFormat.WEBP_LOSSLESS, 100),
            )
            val detail = mutableMapOf<String, Any?>()
            for ((name, format, quality) in formats) {
                val bytes = compress(bitmap, format, quality)
                detail["${name}_icc"] = ImageFacts.hasIccProfile(bytes)
                detail["${name}_p3"] = decode(bytes).colorSpace == colorSpace
            }
            val ok = detail.values.all { it == true }
            record("P07", if (ok) Outcome.VERIFIED else Outcome.REFUTED, detail)
        } catch (e: Throwable) {
            record("P07", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }
}
