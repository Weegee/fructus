// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.wg.fructus.core.codec.Codec
import de.wg.fructus.core.codec.EncodeSpec
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The basics that a shrunk build could lose: the app starts, the native codec loads, and the EXIF tags that
 * the exporter finds by reflection survive. It runs with `make test-device` on the debug build; the same
 * checks by hand on the release APK are in docs/development/device-checks.md.
 */
@RunWith(AndroidJUnit4::class)
class ReleaseSmokeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theStartViewComesUp() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun theNativeJpegEncoderLoadsAndEncodes() {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }
        val bytes = Codec.encode(bitmap, EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Optimal), null, null)
        assertTrue(bytes.size > 100)
        assertEquals(ImageFormat.JPEG, ImageFormat.detect(bytes))
    }

    @Test
    fun exifTagsSurviveAnExportRoundTrip() {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) }
        val file = File(context.cacheDir, "smoke.jpg")
        try {
            val source = Codec.encode(bitmap, EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Optimal), null, null)
            file.writeBytes(source)
            ExifInterface(file).apply { setAttribute(ExifInterface.TAG_MAKE, "TestMake"); setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:01 10:00:00"); saveAttributes() }
            val withExif = file.readBytes()
            val target = File(context.cacheDir, "smoke-copy.jpg").apply { writeBytes(source) }
            Codec.copyExif(withExif, target, 64, 48, "Fructus smoke")
            val copy = ExifInterface(target)
            assertEquals("TestMake", copy.getAttribute(ExifInterface.TAG_MAKE))
            assertEquals("2026:12:01 10:00:00", copy.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            target.delete()
        } finally {
            file.delete()
        }
    }
}
