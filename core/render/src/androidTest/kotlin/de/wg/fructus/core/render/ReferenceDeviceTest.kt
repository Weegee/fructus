// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Half
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime
import java.util.zip.GZIPInputStream
import kotlin.math.abs

/**
 * 10.4-11: renders the reference images of bench/reference with the device driver and compares
 * them with the results of Mesa. Each result is one JSON line in logcat (tag FructusRender); the
 * summary line for tools/probe_report.py (point P16) has the tag FructusProbe, because the test
 * app is uninstalled after the run (`make probe-render` fetches it).
 */
@RunWith(AndroidJUnit4::class)
class ReferenceDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().context
    private val assets = context.assets

    @Test
    fun deviceDriverMatchesMesaWithinHalfFloatPrecision() {
        val cases = JSONObject(assets.open("cases.json").use { it.readBytes().decodeToString() })
        val tolerance = cases.getJSONObject("tolerance")
        val failures = mutableListOf<String>()
        var worstOutput = 0
        var worstUlp = 0
        var renders = 0
        var rendererName = "unknown"
        GlesRenderer(assets).use { renderer ->
            rendererName = renderer.rendererName
            val images = cases.getJSONArray("images")
            val list = cases.getJSONArray("cases")
            val defaultImages = names(cases.getJSONArray("defaultImages"))
            for (i in 0 until images.length()) {
                val image = images.getString(i)
                val source = decode("input/$image.png")
                for (j in 0 until list.length()) {
                    val case = list.getJSONObject(j)
                    val name = case.getString("name")
                    // A case names its images (default: defaultImages) and may ask for a tile size.
                    if (image !in (case.optJSONArray("images")?.let { names(it) } ?: defaultImages)) continue
                    val result = renderer.render(BitmapTileSource(source), params(case), tile = case.optInt("tile", EXPORT_TILE), keepLinear = true)
                    val expected = decode("expected/$image--$name.png")
                    val output8 = maxDifference(result.output, expected)
                    val expectedLinear = readHalf("expected/$image--$name.lin.f16")
                    // A case may also accept a linear value that is close in absolute terms (see cases.json).
                    val absoluteTolerance = case.optJSONObject("tolerance")?.optDouble("linearAbs", 0.0)?.toFloat() ?: 0f
                    val ulp = maxUlp(result.linear!!, expectedLinear, absoluteTolerance)
                    val absolute = maxAbsolute(result.linear, expectedLinear)
                    // A case may loosen the tolerance: with an angle every pixel is resampled.
                    val own = case.optJSONObject("tolerance")
                    val maxOutput = own?.optInt("output8", tolerance.getInt("output8")) ?: tolerance.getInt("output8")
                    val maxUlp = own?.optInt("linearF16Ulp", tolerance.getInt("linearF16Ulp")) ?: tolerance.getInt("linearF16Ulp")
                    val ok = output8 <= maxOutput && ulp <= maxUlp
                    val line = JSONObject()
                        .put("probe", "10.4-11").put("image", image).put("case", name)
                        .put("renderer", renderer.rendererName).put("output8", output8)
                        .put("linearF16Ulp", ulp).put("linearAbs", absolute.toDouble()).put("ok", ok).toString()
                    Log.i("FructusRender", line)
                    if (!ok) failures += line
                    worstOutput = maxOf(worstOutput, output8)
                    worstUlp = maxOf(worstUlp, ulp)
                    renders++
                }
            }
        }
        val summary = JSONObject()
            .put("point", "P16")
            .put("outcome", if (failures.isEmpty()) "VERIFIED" else "REFUTED")
            .put("time", OffsetDateTime.now().toString())
            .put("detail", JSONObject().put("renderer", rendererName).put("renders", renders)
                .put("worst_output8", worstOutput).put("worst_linear_f16_ulp", worstUlp))
            .put("note", if (failures.isEmpty()) JSONObject.NULL else "${failures.size} renders outside the tolerance")
        Log.i("FructusProbe", summary.toString())
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun decode(path: String): Bitmap = assets.open(path).use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = false })!!
    }

    /** The packager stores `.gz` assets unpacked under the name without `.gz`; both forms are read. */
    private fun readHalf(path: String): ShortArray {
        val bytes = runCatching { assets.open(path).use { it.readBytes() } }
            .getOrElse { GZIPInputStream(assets.open("$path.gz")).use { it.readBytes() } }
        return ShortArray(bytes.size / 2) { i -> ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }
    }

    private fun names(array: org.json.JSONArray): List<String> = (0 until array.length()).map { array.getString(it) }

    private fun params(case: JSONObject): RenderParams {
        val g = case.optJSONObject("geometry")
        val crop = g?.optJSONArray("crop")?.let { PixelRect(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3)) }
        return RenderParams(
            sliders = case.optJSONObject("sliders")?.let { s ->
                PointSliders(
                    exposure = s.optInt("exposure"), blackPoint = s.optInt("black_point"), brightness = s.optInt("brightness"),
                    contrast = s.optInt("contrast"), highlights = s.optInt("highlights"), shadows = s.optInt("shadows"),
                    saturation = s.optInt("saturation"), vibrance = s.optInt("vibrance"), warmth = s.optInt("warmth"),
                    tint = s.optInt("tint"),
                )
            } ?: PointSliders(),
            spatial = SpatialSliders(
                sharpness = case.optJSONObject("sliders")?.optInt("sharpness") ?: 0,
                vignette = case.optJSONObject("sliders")?.optInt("vignette") ?: 0,
            ),
            local = LocalSliders(
                brilliance = case.optJSONObject("sliders")?.optInt("brilliance") ?: 0,
                definition = case.optJSONObject("sliders")?.optInt("definition") ?: 0,
                noise = case.optJSONObject("sliders")?.optInt("noise") ?: 0,
            ),
            filter = case.optJSONObject("filter")?.let { FilterParams(it.getString("key"), it.optInt("strength", 100)) } ?: FilterParams(),
            primaries = if (case.optString("primaries", "srgb") == "p3") Primaries.DISPLAY_P3 else Primaries.SRGB,
            geometry = Geometry(g?.optInt("quarterTurns", 0) ?: 0, g?.optBoolean("mirror", false) ?: false, crop,
                g?.optDouble("angle", 0.0) ?: 0.0),
        )
    }

    private fun maxDifference(a: Bitmap, b: Bitmap): Int {
        if (a.width != b.width || a.height != b.height) return 999
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        var max = 0
        for (i in pa.indices) for (shift in intArrayOf(0, 8, 16, 24)) {
            max = maxOf(max, abs((pa[i] ushr shift and 0xff) - (pb[i] ushr shift and 0xff)))
        }
        return max
    }

    /** Largest absolute difference of the linear values: ulps overstate errors on dark values. */
    private fun maxAbsolute(linear: FloatArray, expected: ShortArray): Float {
        if (linear.size != expected.size) return Float.MAX_VALUE
        var max = 0f
        for (i in linear.indices) max = maxOf(max, abs(linear[i] - Half.toFloat(expected[i])))
        return max
    }

    private fun maxUlp(linear: FloatArray, expected: ShortArray, absoluteTolerance: Float): Int {
        if (linear.size != expected.size) return 999
        fun ordered(bits: Int): Int = if (bits and 0x8000 != 0) 0x8000 - bits else bits
        var max = 0
        for (i in linear.indices) {
            if (abs(linear[i] - Half.toFloat(expected[i])) <= absoluteTolerance) continue
            val got = Half.toHalf(linear[i]).toInt() and 0xffff
            max = maxOf(max, abs(ordered(got) - ordered(expected[i].toInt() and 0xffff)))
        }
        return max
    }
}
