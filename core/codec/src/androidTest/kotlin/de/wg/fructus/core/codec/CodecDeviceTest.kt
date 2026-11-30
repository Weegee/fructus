// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.random.Random

/**
 * Device checks for core/codec (M4): T-FMT-1, T-FMT-2, T-ORI-1, T-COL-2, T-META-1, T-Q-1 and
 * encode times (10.4-9). Encoded files and times land in the test app's external cache
 * (fructus-codec/) so that tools on the build machine can check them independently.
 */
@RunWith(AndroidJUnit4::class)
class CodecDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val outDir = File(context.externalCacheDir, "fructus-codec").apply { mkdirs() }

    private fun pattern(
        w: Int,
        h: Int,
        space: ColorSpace = ColorSpace.get(ColorSpace.Named.SRGB),
        alpha: Boolean = false,
        noise: Int = 12,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, alpha, space)
        val rnd = Random(7)
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val r = (x * 255 / w + rnd.nextInt(-noise, noise + 1)).coerceIn(0, 255)
            val g = (y * 255 / h + rnd.nextInt(-noise, noise + 1)).coerceIn(0, 255)
            val b = ((x xor y) and 0xFF)
            val a = if (alpha) listOf(0, 64, 128, 255)[(x / 16 + y / 16) % 4] else 255
            Color.argb(a, r, g, b)
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    private fun decode(bytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }.copy(Bitmap.Config.ARGB_8888, false)

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun save(name: String, bytes: ByteArray) = File(outDir, name).apply { writeBytes(bytes) }

    @Test
    fun losslessFormatsArePixelIdenticalAndJpegDecodes() {  // T-Q-1, T-FMT-1 (device part)
        val src = pattern(640, 480)
        for (format in listOf(ImageFormat.PNG, ImageFormat.WEBP, ImageFormat.JPEG)) {
            val spec = EncodeSpec.forExport(format, ExportQuality.Optimal)
            val bytes = Codec.encode(src, spec, null, null)
            save("fmt1.${format.extension}", bytes)
            assertEquals(format, ImageFormat.detect(bytes))
            val back = decode(bytes)
            assertEquals(640, back.width); assertEquals(480, back.height)
            if (spec.lossless) assertArrayEquals("$format must be lossless", pixels(src), pixels(back))
        }
    }

    @Test
    fun alphaSurvivesPngAndWebpAndJpegGetsWhite() {  // T-FMT-2
        val src = pattern(128, 128, alpha = true)
        val srcPx = pixels(src)
        for (format in listOf(ImageFormat.PNG, ImageFormat.WEBP)) {
            val back = pixels(decode(Codec.encode(src, EncodeSpec.forExport(format, ExportQuality.Optimal), null, null)))
            for (i in srcPx.indices) {
                assertEquals("$format alpha at $i", Color.alpha(srcPx[i]), Color.alpha(back[i]))
                if (Color.alpha(srcPx[i]) == 255) assertEquals("$format colour at $i", srcPx[i], back[i])
            }
        }
        val jpeg = pixels(decode(Codec.encode(src, EncodeSpec.forExport(ImageFormat.JPEG, ExportQuality.Optimal), null, null)))
        val clear = srcPx.indices.first { Color.alpha(srcPx[it]) == 0 && it % 128 in 2..13 && it / 128 in 2..13 }
        assertTrue("transparent pixel becomes white", Color.red(jpeg[clear]) > 245 && Color.green(jpeg[clear]) > 245 && Color.blue(jpeg[clear]) > 245)
    }

    private fun exifMatrix(o: Int) = Matrix().apply {
        when (o) {
            2 -> postScale(-1f, 1f)
            3 -> postRotate(180f)
            4 -> postScale(1f, -1f)
            5 -> { postRotate(90f); postScale(-1f, 1f) }
            6 -> postRotate(90f)
            7 -> { postRotate(270f); postScale(-1f, 1f) }
            8 -> postRotate(270f)
        }
    }

    @Test
    fun allEightOrientationsDecodeUprightAndExportAsOne() {  // T-ORI-1
        val upright = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        val colours = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)  // TL, TR, BL, BR
        for (y in 0 until 32) for (x in 0 until 64) upright.setPixel(x, y, colours[(y / 16) * 2 + x / 32])
        for (o in 1..8) {
            val inverse = Matrix().also { exifMatrix(o).invert(it) }
            val stored = Bitmap.createBitmap(upright, 0, 0, 64, 32, inverse, false)
            val file = save("ori$o.jpg", NativeCodec.encodeJpeg(stored, 95, true, false, null, null))
            ExifInterface(file).apply { setAttribute(ExifInterface.TAG_ORIENTATION, o.toString()); saveAttributes() }
            val image = Codec.decode(file.readBytes())
            assertEquals("orientation $o width", 64, image.bitmap.width)
            assertEquals("orientation $o height", 32, image.bitmap.height)
            for ((i, p) in listOf(16 to 8, 48 to 8, 16 to 24, 48 to 24).withIndex()) {
                val c = image.bitmap.getPixel(p.first, p.second)
                val e = colours[i]
                assertTrue("orientation $o quadrant $i", abs(Color.red(c) - Color.red(e)) < 40 && abs(Color.green(c) - Color.green(e)) < 40 && abs(Color.blue(c) - Color.blue(e)) < 40)
            }
            val out = File(outDir, "ori$o-export.jpg")
            Codec.export(file.readBytes(), image, ExportQuality.Optimal, out, "Fructus test")
            val exif = ExifInterface(out)
            assertEquals(ExifInterface.ORIENTATION_NORMAL, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
            val back = decode(out.readBytes())
            assertEquals(64, back.width); assertEquals(32, back.height)
        }
    }

    private fun oklab(c: Color, connector: ColorSpace.Connector): DoubleArray {
        val v = connector.transform(c.red(), c.green(), c.blue())
        val (r, g, b) = Triple(v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    @Test
    fun displayP3KeepsColourSpaceAndProfile() {  // T-COL-2
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val linear = ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB)
        // Without per-pixel noise: noise measures the JPEG compression loss, not the colour
        // handling. At quality 97 the noisy pattern loses 0.47 to 0.51 even as sRGB without any
        // profile, while the noise-free one stays near 0.2 in both colour spaces.
        val src = pattern(256, 256, p3, noise = 0)
        val toLinear = ColorSpace.connect(p3, linear)
        for (format in listOf(ImageFormat.JPEG, ImageFormat.WEBP, ImageFormat.PNG)) {
            val bytes = Codec.encode(src, EncodeSpec.forExport(format, ExportQuality.Optimal), Codec.iccFor(src, null), null)
            save("p3.${format.extension}", bytes)
            val back = decode(bytes)
            assertEquals("$format colour space", p3, back.colorSpace)
            val backToLinear = ColorSpace.connect(back.colorSpace!!, linear)
            var sum = 0.0
            var n = 0
            for (y in 0 until 256 step 4) for (x in 0 until 256 step 4) {
                val a = oklab(src.getColor(x, y), toLinear)
                val b = oklab(back.getColor(x, y), backToLinear)
                sum += Math.sqrt((0..2).sumOf { (a[it] - b[it]) * (a[it] - b[it]) }) * 100
                n++
            }
            val meanDeltaE = sum / n
            Log.i(TAG, "T-COL-2 $format mean deltaE(Oklab x100) = $meanDeltaE")
            assertTrue("$format mean deltaE $meanDeltaE", meanDeltaE < 0.5)
        }
    }

    @Test
    fun exifTravelsWithEachFormat() {  // T-META-1, T-META-2
        val src = pattern(320, 240)
        for (format in listOf(ImageFormat.JPEG, ImageFormat.PNG, ImageFormat.WEBP)) {
            val sourceFile = save("meta-src.${format.extension}", Codec.encode(src, EncodeSpec.forExport(format, ExportQuality.Optimal), null, null))
            ExifInterface(sourceFile).apply {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:11:30 12:34:56")
                setAttribute(ExifInterface.TAG_MAKE, "Google")
                setAttribute(ExifInterface.TAG_MODEL, "Pixel 8 Pro")
                setLatLong(52.52, 13.405)
                saveAttributes()
            }
            val sourceBytes = sourceFile.readBytes()
            val image = Codec.decode(sourceBytes)
            for (removeLocation in listOf(false, true)) {
                val out = File(outDir, "meta-$removeLocation.${format.extension}")
                Codec.export(sourceBytes, image, ExportQuality.Optimal, out, "Fructus test", removeLocation)
                val exif = ExifInterface(out)
                assertEquals("$format date", "2026:11:30 12:34:56", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                assertEquals("$format make", "Google", exif.getAttribute(ExifInterface.TAG_MAKE))
                assertEquals("$format model", "Pixel 8 Pro", exif.getAttribute(ExifInterface.TAG_MODEL))
                assertEquals("$format software", "Fructus test", exif.getAttribute(ExifInterface.TAG_SOFTWARE))
                val latLong = exif.latLong
                if (removeLocation) {
                    assertNull("$format GPS removed", latLong)
                } else {
                    assertNotNull("$format GPS kept", latLong)
                    assertEquals(52.52, latLong!![0], 1e-4)
                }
                assertEquals(format, ImageFormat.detect(out.readBytes()))
            }
        }
    }

    @Test
    fun heifSourceIsSavedAsJpeg() {  // T-FMT-1 (HEIF part)
        val heif = context.assets.open("pattern.heic").use { it.readBytes() }
        assertEquals(ImageFormat.HEIF, ImageFormat.detect(heif))
        val image = Codec.decode(heif)
        val out = File(outDir, "from-heic.jpg")
        Codec.export(heif, image, ExportQuality.Optimal, out, "Fructus test")
        assertEquals(ImageFormat.JPEG, ImageFormat.detect(out.readBytes()))
        val back = decode(out.readBytes())
        assertEquals(image.width, back.width); assertEquals(image.height, back.height)
    }

    @Test
    fun encodeTimesOn12Megapixels() {  // 10.4-9
        val src = pattern(4000, 3000)
        val cases = listOf(
            "jpegli q${EncodeSpec.OPTIMAL_JPEG_QUALITY} 444 progressive" to { NativeCodec.encodeJpeg(src, EncodeSpec.OPTIMAL_JPEG_QUALITY, true, true, null, null) },
            "jpegli q75 420 progressive" to { NativeCodec.encodeJpeg(src, 75, false, true, null, null) },
            "platform JPEG q95" to { ByteArrayOutputStream().also { src.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray() },
            "libwebp lossless m4" to { NativeCodec.encodeWebp(src, true, 75, 4, true, null, null) },
            "libwebp lossy q80 m4" to { NativeCodec.encodeWebp(src, false, 80, 4, false, null, null) },
            "platform WebP lossless" to { ByteArrayOutputStream().also { src.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it) }.toByteArray() },
            "platform PNG" to { ByteArrayOutputStream().also { src.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() },
        )
        val report = StringBuilder("encoder,median_ms,bytes\n")
        for ((name, run) in cases) {
            var size = 0
            val times = (1..3).map {
                val t0 = System.nanoTime()
                size = run().size
                (System.nanoTime() - t0) / 1_000_000
            }.sorted()
            report.append("$name,${times[1]},$size\n")
            Log.i(TAG, "10.4-9 $name: median ${times[1]} ms, $size bytes")
        }
        File(outDir, "encode-times.csv").writeText(report.toString())
    }

    private companion object {
        const val TAG = "FructusCodecTest"
    }
}
