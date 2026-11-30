// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.app.Instrumentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Shared helpers of the instrumented probes. */
object ProbeTestSupport {
    val instrumentation: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val target: Context get() = instrumentation.targetContext
    val testContext: Context get() = instrumentation.context

    /** Appends a measurement line and fails only if the line was not written. */
    fun record(point: String, outcome: ProbeLog.Outcome, detail: Map<String, Any?> = emptyMap(), note: String? = null) {
        ProbeLog.append(target, point, outcome, detail, note)
        val last = ProbeLog.lines(target).lastOrNull().orEmpty()
        assertTrue("line for $point not written", last.contains("\"point\":\"$point\""))
    }

    fun shellBytes(command: String): ByteArray {
        val fd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
    }

    /** The camera JPEG that tools/probe.sh copied on the phone, or null. */
    fun cameraJpeg(): ByteArray? {
        val bytes = shellBytes("cat /data/local/tmp/fructus-probe/camera.jpg")
        return if (bytes.size >= 3 && ImageFacts.formatOf(bytes) == "jpeg") bytes else null
    }

    fun decode(bytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, _, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    fun compress(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(format, quality, out)
        return out.toByteArray()
    }
}
