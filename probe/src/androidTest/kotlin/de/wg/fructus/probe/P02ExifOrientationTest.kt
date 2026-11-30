// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.record
import de.wg.fructus.probe.ProbeTestSupport.target
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** P02: JPEG decoding applies EXIF orientations 1 to 8. */
@RunWith(AndroidJUnit4::class)
class P02ExifOrientationTest {
    private val w = 40
    private val h = 20

    @Test
    fun measure() {
        try {
            val stored = storedImage()
            val ok = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for (o in 1..8) {
                if (check(o, stored)) ok += o.toString() else failed += o.toString()
            }
            val detail = mapOf("ok_orientations" to ok, "failed_orientations" to failed)
            record("P02", if (failed.isEmpty()) Outcome.VERIFIED else Outcome.REFUTED, detail)
        } catch (e: Throwable) {
            record("P02", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }

    private fun storedImage(): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        val quadrants = listOf(
            0xFFFF0000.toInt() to floatArrayOf(0f, 0f, w / 2f, h / 2f),
            0xFF00FF00.toInt() to floatArrayOf(w / 2f, 0f, w.toFloat(), h / 2f),
            0xFF0000FF.toInt() to floatArrayOf(0f, h / 2f, w / 2f, h.toFloat()),
            0xFFFFFFFF.toInt() to floatArrayOf(w / 2f, h / 2f, w.toFloat(), h.toFloat()),
        )
        for ((color, r) in quadrants) {
            paint.color = color
            canvas.drawRect(r[0], r[1], r[2], r[3], paint)
        }
        return bitmap
    }

    private fun check(o: Int, stored: Bitmap): Boolean {
        val file = File(target.cacheDir, "exif-$o.jpg")
        file.outputStream().use { stored.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, o.toString())
            saveAttributes()
        }
        val upright = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val (uw, uh) = Orientation.uprightSize(o, w, h)
        if (upright.width != uw || upright.height != uh) return false
        val centers = listOf(uw / 4 to uh / 4, 3 * uw / 4 to uh / 4, uw / 4 to 3 * uh / 4, 3 * uw / 4 to 3 * uh / 4)
        return centers.all { (x, y) ->
            val (sx, sy) = Orientation.storedPoint(o, w, h, x, y)
            close(upright.getPixel(x, y), stored.getPixel(sx, sy))
        }
    }

    private fun close(a: Int, b: Int): Boolean =
        abs(Color.red(a) - Color.red(b)) <= 60 &&
            abs(Color.green(a) - Color.green(b)) <= 60 &&
            abs(Color.blue(a) - Color.blue(b)) <= 60
}
