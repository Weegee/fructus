// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.wg.fructus.MainActivity
import de.wg.fructus.core.codec.Codec
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.core.io.ReplaceResult
import de.wg.fructus.core.io.SafeReplace
import de.wg.fructus.core.render.BitmapTileSource
import de.wg.fructus.core.render.Geometry
import de.wg.fructus.core.render.GlesRenderer
import de.wg.fructus.core.render.PixelRect
import de.wg.fructus.core.render.PixelSize
import de.wg.fructus.core.render.PointSliders
import de.wg.fructus.core.render.RenderParams
import de.wg.fructus.toRenderParams
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Export pipeline and targets on the phone; none of these need the screen. Entries the tests
 * create in MediaStore are removed again.
 */
@RunWith(AndroidJUnit4::class)
class TargetsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = mutableListOf<Uri>()
    private val dir = File(context.cacheDir, "device-test").apply { mkdirs() }

    @After
    fun cleanUp() {
        created.forEach { runCatching { resolver.delete(it, null, null) } }
        dir.deleteRecursively()
    }

    private fun jpeg(w: Int, h: Int, space: ColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)): File {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, false, space)
        for (y in 0 until h step 8) for (x in 0 until w step 8) b.setPixel(x, y, (x * 31 + y * 17) or 0xff000000.toInt())
        return File(dir, "source-${w}x$h.jpg").apply { outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
    }

    private fun export(source: File, params: RenderParams, options: ExportOptions = ExportOptions()): ExportedFile = runBlocking {
        GlesRenderer(context.assets).use { renderer ->
            Exporter(dir, "Fructus device test").export(source, "PXL_test.jpg", params, options) { bitmap, p ->
                renderer.render(BitmapTileSource(bitmap), p).output
            }
        }
    }

    @Test
    fun exportsTwelveMegapixelsAtFullSize() {
        val source = jpeg(4000, 3000)
        val start = System.nanoTime()
        val out = export(source, RenderParams(PointSliders(exposure = 25)))
        Log.i("FructusTest", "export 12 MP: ${(System.nanoTime() - start) / 1_000_000} ms, ${out.bytes} bytes")
        val info = ImageDecoder.decodeBitmap(ImageDecoder.createSource(out.file))
        assertEquals(4000, info.width)
        assertEquals(3000, info.height)
        assertEquals("PXL_test.jpg", out.name)
        assertTrue(Exporter.decodes(out.file))
    }

    @Test
    fun hiddenLocationIsDroppedAndRealOneKept() {
        // MediaStore zeroes GPS values for apps without ACCESS_MEDIA_LOCATION: tags stay, rationals become 0/0.
        val hidden = File(dir, "hidden.jpg").apply { writeBytes(withGps(jpeg(320, 240).readBytes(), lat = intArrayOf(0, 0, 0, 0, 0, 0))) }
        val e = ExifInterface(hidden)
        assertTrue("lat=${e.getAttribute(ExifInterface.TAG_GPS_LATITUDE)} latLong=${e.latLong?.toList()}", Codec.locationHidden(hidden.readBytes()))
        val out = export(hidden, RenderParams())
        assertNull(ExifInterface(out.file).getAttribute(ExifInterface.TAG_GPS_LATITUDE))

        val real = File(dir, "real.jpg").apply { writeBytes(withGps(jpeg(320, 240).readBytes(), lat = intArrayOf(48, 1, 6, 1, 0, 1))) }
        assertFalse(Codec.locationHidden(real.readBytes()))
        assertTrue(Codec.hasLocation(real.readBytes()))
        val kept = ExifInterface(export(real, RenderParams()).file).latLong!!
        assertEquals(48.1, kept[0], 1e-4)
    }

    /** [jpeg] with an EXIF block holding only GPS latitude and longitude, both [lat] (d, m, s as rationals). */
    private fun withGps(jpeg: ByteArray, lat: IntArray): ByteArray {
        val b = java.io.ByteArrayOutputStream()
        val d = java.io.DataOutputStream(b)
        fun entry(tag: Int, type: Int, count: Int, value: Int) { d.writeShort(tag); d.writeShort(type); d.writeInt(count); d.writeInt(value) }
        val gpsOffset = 8 + 2 + 12 + 4
        val dataOffset = gpsOffset + 2 + 4 * 12 + 4
        d.writeBytes("MM"); d.writeShort(42); d.writeInt(8)
        d.writeShort(1); entry(0x8825, 4, 1, gpsOffset); d.writeInt(0)
        d.writeShort(4)
        entry(1, 2, 2, 'N'.code shl 24); entry(2, 5, 3, dataOffset)
        entry(3, 2, 2, 'E'.code shl 24); entry(4, 5, 3, dataOffset + 24)
        d.writeInt(0)
        repeat(2) { lat.forEach(d::writeInt) }
        val app1 = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + b.toByteArray()
        val seg = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((app1.size + 2) shr 8).toByte(), (app1.size + 2).toByte())
        return jpeg.copyOfRange(0, 2) + seg + app1 + jpeg.copyOfRange(2, jpeg.size)
    }

    @Test
    fun smallerIsSmaller() {
        val source = jpeg(2000, 1500)
        val optimal = export(source, RenderParams()).bytes
        val smaller = export(source, RenderParams(), ExportOptions(quality = ExportQuality.Level(50))).bytes
        assertTrue("$smaller < $optimal", smaller < optimal)
    }

    @Test
    fun editedCropAndAngleExportExactlyTheCropPixels() { // T-RES-1, from the edit state to the file
        val source = jpeg(4000, 3000)
        for (crop in listOf(
            Crop(quarterTurns = 1, mirror = true, centerX = 50_000, centerY = -30_000, width = 400_000, height = 600_000),
            Crop(quarterTurns = 3, angleTenths = -42, width = 500_000, height = 500_000),
        )) {
            val state = EditState().withCrop(crop)
            val out = runBlocking {
                GlesRenderer(context.assets).use { renderer ->
                    Exporter(dir, "Fructus device test").export(source, "PXL_test.jpg", { size -> state.toRenderParams(size) }, ExportOptions()) { bitmap, p ->
                        renderer.render(BitmapTileSource(bitmap), p).output
                    }
                }
            }
            val expected = crop.pixels(crop.upright(ImageSize(4000, 3000)))
            val info = ImageDecoder.decodeBitmap(ImageDecoder.createSource(out.file))
            assertEquals(expected.width, info.width)
            assertEquals(expected.height, info.height)
        }
    }

    @Test
    fun straightenedCropKeepsAndSizesTheGainmap() { // T-HDR-1
        val image = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        image.setPixels(IntArray(1200 * 900) { i -> Color.rgb(i % 1200 * 255 / 1200, i / 1200 * 255 / 900, 128) }, 0, 1200, 0, 0, 1200, 900)
        val contents = Bitmap.createBitmap(300, 225, Bitmap.Config.ALPHA_8)
        contents.setPixels(IntArray(300 * 225) { i -> Color.argb(i % 300 * 255 / 300, 0, 0, 0) }, 0, 300, 0, 0, 300, 225)
        image.gainmap = Gainmap(contents).apply {
            setRatioMax(4f, 4f, 4f)
            setDisplayRatioForFullHdr(4f)
        }
        val source = File(dir, "hdr-source.jpg").apply { outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
        val geometry = Geometry(0, false, PixelRect(100, 50, 800, 600), 4.0)
        val out = export(source, RenderParams(geometry = geometry))
        assertTrue(out.canKeepHdr)
        assertTrue(out.hasGainmap)
        val back = ImageDecoder.decodeBitmap(ImageDecoder.createSource(out.file)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
        assertEquals(800, back.width)
        assertEquals(600, back.height)
        // Quarter resolution: 100..900 / 4 = 25..225 and 50..650 / 4 = 12.5..162.5, widened to 25..225 and 12..163.
        val gainmap = back.gainmap!!.gainmapContents
        assertEquals(PixelSize(200, 151), PixelSize(gainmap.width, gainmap.height))
    }

    @Test
    fun displayP3StaysDisplayP3() {
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val out = export(jpeg(640, 480, p3), RenderParams())
        val back = ImageDecoder.decodeBitmap(ImageDecoder.createSource(out.file)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
        assertEquals(p3, back.colorSpace)
    }

    @Test
    fun saveCopyLandsInPicturesFructus() = assertCopyLandsIn(CopyFolder.Fructus)

    /** The other folder of the settings; Android lets an app put its own images there without a permission. */
    @Test
    fun saveCopyLandsBesideTheCameraPhotos() = assertCopyLandsIn(CopyFolder.Camera)

    private fun assertCopyLandsIn(folder: CopyFolder.Media) {
        val out = export(jpeg(800, 600), RenderParams())
        val uri = Targets.saveCopy(context, out.file, "fructus-device-test.jpg", out.mimeType, folder).also { created += it }
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_PENDING), null, null, null)!!.use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(folder.relativePath, c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        val bytes = resolver.openInputStream(uri)!!.use { it.readBytes() }
        assertArrayEquals(out.file.readBytes(), bytes)
    }

    @Test
    fun safeReplaceWritesAndChecks() {
        val first = export(jpeg(800, 600), RenderParams())
        val uri = Targets.saveCopy(context, first.file, "fructus-device-test-replace.jpg", first.mimeType).also { created += it }
        val backup = File(dir, "backup").apply { writeBytes(first.file.readBytes()) }
        val second = export(jpeg(800, 600), RenderParams(PointSliders(exposure = 50)))
        val result = SafeReplace(Exporter::decodes).replace(second.file, backup, SourceAccess.Target(resolver, uri))
        assertEquals(ReplaceResult.Replaced, result)
        assertArrayEquals(second.file.readBytes(), resolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test
    fun ownImageGoesToTheTrashWithoutPrompt() {
        val out = export(jpeg(320, 240), RenderParams())
        val uri = Targets.saveCopy(context, out.file, "fructus-device-test-trash.jpg", out.mimeType).also { created += it }
        assertTrue(Targets.trashDirect(context, uri))
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
        resolver.update(uri, values, null, null)
    }

    @Test
    fun shareUsesTheOwnFileProvider() {
        val out = export(jpeg(320, 240), RenderParams())
        val chooser = Targets.shareIntent(context, out.file, out.name, out.mimeType, "Share")
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals(SourceAccess.ownAuthority(context), uri.authority)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("image/jpeg", send.type)
        assertArrayEquals(out.file.readBytes(), resolver.openInputStream(uri)!!.use { it.readBytes() })
        val excluded = chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ComponentName::class.java)!!
        assertEquals(listOf(ComponentName(context, MainActivity::class.java)), excluded.toList())
    }
}
