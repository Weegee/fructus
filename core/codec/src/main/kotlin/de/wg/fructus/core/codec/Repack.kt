// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Lossless size tricks for "Optimal never larger than the original" that need no encoder: PNG
 * pixel data deflated once more at the highest level, and a look into a WebP file to tell lossy from
 * lossless. Pure Java, so both run as JVM tests.
 */
object Repack {
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)

    /**
     * [png] with its IDAT chunks inflated and deflated again at level 9 as one chunk. Every other chunk
     * stays as it is; the pixels do not change. Returns [png] itself when it is not a PNG this can read or
     * when the result would not be smaller.
     */
    fun recompressPng(png: ByteArray): ByteArray {
        if (png.size < 8 + 12 || !png.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) return png
        val chunks = ArrayList<Triple<String, Int, Int>>() // type, data offset, data length
        var pos = 8
        while (pos + 12 <= png.size) {
            val len = ByteBuffer.wrap(png, pos, 4).int
            if (len < 0 || pos + 12L + len > png.size) return png
            chunks += Triple(String(png, pos + 4, 4, Charsets.ISO_8859_1), pos + 8, len)
            pos += 12 + len
        }
        if (pos != png.size || chunks.none { it.first == "IDAT" }) return png
        val joined = ByteArrayOutputStream()
        for ((type, offset, len) in chunks) if (type == "IDAT") joined.write(png, offset, len)
        val raw = try {
            inflate(joined.toByteArray())
        } catch (e: java.util.zip.DataFormatException) {
            return png
        }
        val packed = deflate(raw)
        val out = ByteArrayOutputStream(png.size)
        out.write(PNG_SIGNATURE)
        var idatWritten = false
        for ((type, offset, len) in chunks) {
            if (type == "IDAT") {
                if (!idatWritten) {
                    chunk(out, "IDAT", packed, 0, packed.size)
                    idatWritten = true
                }
            } else {
                chunk(out, type, png, offset, len)
            }
        }
        return if (out.size() < png.size) out.toByteArray() else png
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size * 3)
            val buffer = ByteArray(1 shl 16)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw java.util.zip.DataFormatException("truncated")
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 64)
            val buffer = ByteArray(1 shl 16)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray, offset: Int, len: Int) {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        out.write(ByteBuffer.allocate(4).putInt(len).array())
        out.write(typeBytes)
        out.write(data, offset, len)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data, offset, len)
        out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
    }

    /**
     * Whether the WebP file [bytes] stores its image lossless (VP8L). Lossy (VP8, also with a separate
     * alpha plane) and anything not recognised as WebP give false.
     */
    fun isLosslessWebp(bytes: ByteArray): Boolean {
        fun tag(at: Int) = if (at + 4 <= bytes.size) String(bytes, at, 4, Charsets.ISO_8859_1) else ""
        if (tag(0) != "RIFF" || tag(8) != "WEBP") return false
        var pos = 12
        while (pos + 8 <= bytes.size) {
            when (tag(pos)) {
                "VP8L" -> return true
                "VP8 " -> return false
            }
            val size = ByteBuffer.wrap(bytes, pos + 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
            if (size < 0) return false
            // Chunks are padded to an even length.
            pos += 8 + size + (size and 1)
        }
        return false
    }
}
