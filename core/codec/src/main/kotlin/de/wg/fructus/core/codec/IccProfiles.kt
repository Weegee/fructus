// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.codec

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.math.roundToInt

/** Reads embedded ICC profiles and writes simple matrix/TRC profiles. */
object IccProfiles {

    /** The embedded ICC profile of an encoded image, or null if it has none or cannot be read. */
    fun extract(file: ByteArray): ByteArray? = runCatching {
        when (ImageFormat.detect(file)) {
            ImageFormat.JPEG -> fromJpeg(file)
            ImageFormat.PNG -> fromPng(file)
            ImageFormat.WEBP -> fromWebp(file)
            ImageFormat.HEIF -> fromHeif(file)
            null -> null
        }
    }.getOrNull()

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, i: Int) = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()
    private fun u32le(b: ByteArray, i: Int) =
        (0..3).fold(0L) { acc, k -> acc or ((b[i + k].toLong() and 0xFF) shl (8 * k)) }
    private fun ascii(b: ByteArray, i: Int, n: Int) = String(b, i, n, Charsets.ISO_8859_1)

    /** APP2 "ICC_PROFILE\0" segments, joined in sequence order. */
    private fun fromJpeg(b: ByteArray): ByteArray? {
        val chunks = sortedMapOf<Int, ByteArray>()
        var i = 2
        while (i + 4 <= b.size && b[i] == 0xFF.toByte()) {
            val marker = b[i + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) break  // start of scan, end of image
            val len = u16(b, i + 2)
            if (marker == 0xE2 && len >= 16 && ascii(b, i + 4, 12) == "ICC_PROFILE\u0000") {
                val seq = b[i + 16].toInt() and 0xFF
                chunks[seq] = b.copyOfRange(i + 18, i + 2 + len)
            }
            i += 2 + len
        }
        if (chunks.isEmpty()) return null
        return ByteArrayOutputStream().apply { chunks.values.forEach { write(it) } }.toByteArray()
    }

    /** iCCP chunk: name, NUL, compression method 0, zlib data. */
    private fun fromPng(b: ByteArray): ByteArray? {
        var i = 8
        while (i + 8 <= b.size) {
            val len = u32(b, i).toInt()
            if (len < 0) return null
            val type = ascii(b, i + 4, 4)
            if (type == "iCCP") {
                var p = i + 8
                while (b[p] != 0.toByte()) p++
                return inflate(b.copyOfRange(p + 2, i + 8 + len))
            }
            if (type == "IDAT" || type == "IEND") return null
            i += 12 + len
        }
        return null
    }

    /** No real profile comes near this; a larger one is a decompression bomb. */
    private const val MAX_PROFILE_BYTES = 4 shl 20

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buf, 0, n)
            if (out.size() > MAX_PROFILE_BYTES) {
                inflater.end()
                throw IllegalArgumentException("the ICC profile inflates to more than $MAX_PROFILE_BYTES bytes")
            }
        }
        inflater.end()
        return out.toByteArray()
    }

    /** ICCP chunk of an extended WebP file. */
    private fun fromWebp(b: ByteArray): ByteArray? {
        var i = 12
        while (i + 8 <= b.size) {
            val len = u32le(b, i + 4).toInt()
            if (len < 0) return null
            if (ascii(b, i, 4) == "ICCP") return b.copyOfRange(i + 8, i + 8 + len)
            i += 8 + len + (len and 1)
        }
        return null
    }

    /** colr box of type prof or rICC inside meta/iprp/ipco. */
    private fun fromHeif(b: ByteArray): ByteArray? {
        fun boxes(from: Int, to: Int): Sequence<Triple<String, Int, Int>> = sequence {
            var i = from
            while (i + 8 <= to) {
                var size = u32(b, i)
                var header = 8
                if (size == 1L) { size = (u32(b, i + 8) shl 32) or u32(b, i + 12); header = 16 }
                if (size == 0L) size = (to - i).toLong()
                if (size < header || size > to - i) break
                yield(Triple(ascii(b, i + 4, 4), i + header, (i + size).toInt()))
                i += size.toInt()
            }
        }
        val meta = boxes(0, b.size).firstOrNull { it.first == "meta" } ?: return null
        val iprp = boxes(meta.second + 4, meta.third).firstOrNull { it.first == "iprp" } ?: return null
        val ipco = boxes(iprp.second, iprp.third).firstOrNull { it.first == "ipco" } ?: return null
        val colr = boxes(ipco.second, ipco.third).firstOrNull {
            it.first == "colr" && ascii(b, it.second, 4).let { t -> t == "prof" || t == "rICC" }
        } ?: return null
        return b.copyOfRange(colr.second + 4, colr.third)
    }

    /**
     * An RGB colour space described by CIE xy chromaticities of the primaries and white point
     * and the ICC parametric curve g, a, b, c, d, e, f (type 4: Y = (aX+b)^g + e for X >= d,
     * else cX + f).
     */
    data class RgbSpace(
        val name: String,
        val primaries: DoubleArray,  // rx, ry, gx, gy, bx, by
        val whitePoint: DoubleArray,  // wx, wy
        val transfer: DoubleArray,  // g, a, b, c, d, e, f
    )

    /** Display P3: P3 primaries, D65 and the sRGB curve. */
    val DISPLAY_P3 = RgbSpace(
        "Display P3",
        doubleArrayOf(0.680, 0.320, 0.265, 0.690, 0.150, 0.060),
        doubleArrayOf(0.3127, 0.3290),
        doubleArrayOf(2.4, 1 / 1.055, 0.055 / 1.055, 1 / 12.92, 0.04045, 0.0, 0.0),
    )

    /**
     * ICC v4 display profile (matrix and parametric TRC) for [space]: header, desc, cprt,
     * wtpt, chad and the colorant and curve tags, adapted to D50 with Bradford.
     */
    fun write(space: RgbSpace): ByteArray {
        val toXyz = rgbToXyz(space.primaries, space.whitePoint)
        val adapt = bradford(xyToXyz(space.whitePoint[0], space.whitePoint[1]), D50)
        val d50Matrix = multiply(adapt, toXyz)
        val tags = linkedMapOf(
            "desc" to mluc(space.name),
            "cprt" to mluc("No copyright, use freely"),
            "wtpt" to xyzTag(D50),
            "chad" to sf32(adapt),
            "rXYZ" to xyzTag(column(d50Matrix, 0)),
            "gXYZ" to xyzTag(column(d50Matrix, 1)),
            "bXYZ" to xyzTag(column(d50Matrix, 2)),
            "rTRC" to para(space.transfer),
        )
        tags["gTRC"] = tags.getValue("rTRC")
        tags["bTRC"] = tags.getValue("rTRC")
        // Lay out tag data, sharing identical blocks (the three TRCs).
        val headerAndTable = 128 + 4 + 12 * tags.size
        val offsets = HashMap<ByteArray, Int>()  // arrays compare by identity
        var pos = headerAndTable
        val data = ByteArrayOutputStream()
        for (block in tags.values) {
            if (offsets.containsKey(block)) continue
            offsets[block] = pos
            data.write(block)
            val pad = (4 - block.size % 4) % 4
            data.write(ByteArray(pad))
            pos += block.size + pad
        }
        val out = ByteBuffer.allocate(pos).order(ByteOrder.BIG_ENDIAN)
        out.putInt(pos)
        out.put("    ".toByteArray()).putInt(0x04300000)  // CMM none, version 4.3
        out.put("mntrRGB XYZ ".toByteArray(Charsets.US_ASCII))
        out.put(ByteArray(12))  // date
        out.put("acsp".toByteArray()).put(ByteArray(24))  // platform, flags, device, attributes
        out.putInt(0)  // rendering intent: perceptual
        D50.forEach { out.putInt(s15(it)) }
        out.put(ByteArray(4 + 16 + 28))  // creator, ID, reserved
        out.putInt(tags.size)
        for ((sig, block) in tags) {
            out.put(sig.toByteArray(Charsets.US_ASCII)).putInt(offsets.getValue(block)).putInt(block.size)
        }
        out.put(data.toByteArray())
        return out.array()
    }

    private val D50 = doubleArrayOf(0.9642, 1.0, 0.8249)

    private fun s15(v: Double): Int = (v * 65536.0).roundToInt()

    private fun xyzTag(xyz: DoubleArray) = ByteBuffer.allocate(20).apply {
        put("XYZ ".toByteArray()).putInt(0); xyz.forEach { putInt(s15(it)) }
    }.array()

    private fun sf32(m: Array<DoubleArray>) = ByteBuffer.allocate(8 + 36).apply {
        put("sf32".toByteArray()).putInt(0); m.forEach { row -> row.forEach { putInt(s15(it)) } }
    }.array()

    private fun para(t: DoubleArray) = ByteBuffer.allocate(12 + 28).apply {
        put("para".toByteArray()).putInt(0).putShort(3).putShort(0)
        // Function type 3: Y = (aX+b)^g for X >= d, else cX (e and f are zero in our spaces).
        for (k in 0..4) putInt(s15(t[k]))
    }.array()

    private fun mluc(text: String): ByteArray {
        val utf16 = text.toByteArray(Charsets.UTF_16BE)
        return ByteBuffer.allocate(28 + utf16.size).apply {
            put("mluc".toByteArray()).putInt(0).putInt(1).putInt(12)
            put("enUS".toByteArray()).putInt(utf16.size).putInt(28).put(utf16)
        }.array()
    }

    private fun xyToXyz(x: Double, y: Double) = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)

    private fun column(m: Array<DoubleArray>, c: Int) = doubleArrayOf(m[0][c], m[1][c], m[2][c])

    private fun rgbToXyz(p: DoubleArray, w: DoubleArray): Array<DoubleArray> {
        val r = xyToXyz(p[0], p[1]); val g = xyToXyz(p[2], p[3]); val b = xyToXyz(p[4], p[5])
        val m = arrayOf(
            doubleArrayOf(r[0], g[0], b[0]), doubleArrayOf(r[1], g[1], b[1]), doubleArrayOf(r[2], g[2], b[2]),
        )
        val s = apply(invert(m), xyToXyz(w[0], w[1]))
        return Array(3) { i -> DoubleArray(3) { j -> m[i][j] * s[j] } }
    }

    private fun bradford(src: DoubleArray, dst: DoubleArray): Array<DoubleArray> {
        val b = arrayOf(
            doubleArrayOf(0.8951, 0.2664, -0.1614),
            doubleArrayOf(-0.7502, 1.7135, 0.0367),
            doubleArrayOf(0.0389, -0.0685, 1.0296),
        )
        val s = apply(b, src); val d = apply(b, dst)
        val scale = Array(3) { i -> DoubleArray(3) { j -> if (i == j) d[i] / s[i] else 0.0 } }
        return multiply(invert(b), multiply(scale, b))
    }

    private fun apply(m: Array<DoubleArray>, v: DoubleArray) =
        DoubleArray(3) { i -> m[i][0] * v[0] + m[i][1] * v[1] + m[i][2] * v[2] }

    private fun multiply(a: Array<DoubleArray>, b: Array<DoubleArray>) =
        Array(3) { i -> DoubleArray(3) { j -> (0..2).sumOf { a[i][it] * b[it][j] } } }

    private fun invert(m: Array<DoubleArray>): Array<DoubleArray> {
        val (a, b, c) = m[0].toList(); val (d, e, f) = m[1].toList(); val (g, h, k) = m[2].toList()
        val det = a * (e * k - f * h) - b * (d * k - f * g) + c * (d * h - e * g)
        return arrayOf(
            doubleArrayOf((e * k - f * h) / det, (c * h - b * k) / det, (b * f - c * e) / det),
            doubleArrayOf((f * g - d * k) / det, (a * k - c * g) / det, (c * d - a * f) / det),
            doubleArrayOf((d * h - e * g) / det, (b * g - a * h) / det, (a * e - b * d) / det),
        )
    }
}
