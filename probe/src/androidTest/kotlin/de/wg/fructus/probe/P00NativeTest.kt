// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.core.codec.NativeCodec
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.record
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** P00: the NDK library loads; device, API level and build. This test checks the scaffold. */
@RunWith(AndroidJUnit4::class)
class P00NativeTest {
    @Test
    fun measure() {
        val device = mapOf("model" to Build.MODEL, "sdk" to Build.VERSION.SDK_INT, "build_id" to Build.ID)
        val version = try {
            NativeCodec.version()
        } catch (e: Throwable) {
            record("P00", Outcome.REFUTED, device + ("error" to e.javaClass.simpleName))
            throw e
        }
        val ok = version == "fructus-native 1"
        record("P00", if (ok) Outcome.VERIFIED else Outcome.REFUTED, mapOf("version" to version) + device)
        assertEquals("fructus-native 1", version)
    }
}
