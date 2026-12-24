// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.framegate

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import kotlin.math.sin

/**
 * Serves synthetic pictures (gradients with fine detail), so no measurement opens a photo of the phone: [NAME] at
 * 2048 x 1536 for the frame gate, `12mp.jpg`, `12mp-p3.jpg` (Display P3) and `50mp.jpg` for tools/measure-phone.py.
 */
class PictureProvider : ContentProvider() {
    private class Picture(val width: Int, val height: Int, val space: ColorSpace.Named = ColorSpace.Named.SRGB)

    private val pictures = mapOf(
        NAME to Picture(2048, 1536),
        "12mp.jpg" to Picture(4080, 3072),
        "12mp-p3.jpg" to Picture(4080, 3072, ColorSpace.Named.DISPLAY_P3),
        "50mp.jpg" to Picture(8160, 6120),
    )

    @Synchronized
    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment
        val picture = pictures[name] ?: throw FileNotFoundException("no picture $name")
        return File(context!!.cacheDir, name!!).also { if (!it.exists()) write(it, picture) }
    }

    private fun write(target: File, picture: Picture) {
        val w = picture.width
        val h = picture.height
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, false, ColorSpace.get(picture.space))
        val row = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val detail = ((x * 7 + y * 13) % 29) - 14
                val r = (x * 255 / w + detail).coerceIn(0, 255)
                val g = (y * 255 / h + detail).coerceIn(0, 255)
                val b = (128 + 100 * sin((x + y) / 200.0)).toInt().coerceIn(0, 255)
                row[x] = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bitmap.recycle()
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) uri.lastPathSegment else if (it == OpenableColumns.SIZE) file(uri).length() else null })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    companion object {
        const val NAME = "frame-gate.jpg"
        val URI: Uri = Uri.parse("content://de.wg.fructus.framegate.picture/$NAME")
    }
}
