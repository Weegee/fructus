// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.probe

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.wg.fructus.probe.ProbeLog.Outcome
import de.wg.fructus.probe.ProbeTestSupport.record
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** P08: the app puts an image URI on the clipboard and reads it back while it has focus. */
@RunWith(AndroidJUnit4::class)
class P08ClipboardTest {
    @Test
    fun measure() {
        try {
            ActivityScenario.launch(ProbeActivity::class.java).use { s ->
                var uri: Uri? = null
                s.onActivity { a ->
                    val dir = File(a.cacheDir, "clip").apply { mkdirs() }
                    val file = File(dir, "probe.png")
                    val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    val u = FileProvider.getUriForFile(a, "de.wg.fructus.probe.files", file)
                    a.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newUri(a.contentResolver, "Fructus probe", u))
                    uri = u
                }
                var focused = false
                val deadline = System.currentTimeMillis() + 5000
                while (!focused && System.currentTimeMillis() < deadline) {
                    s.onActivity { focused = it.hasWindowFocus() }
                    if (!focused) Thread.sleep(100)
                }
                if (!focused) {
                    record("P08", Outcome.BLOCKED, mapOf("focused" to false), "no window focus")
                    return
                }
                var uriEqual = false
                var mimePng = false
                s.onActivity { a ->
                    val clipboard = a.getSystemService(ClipboardManager::class.java)
                    uriEqual = clipboard.primaryClip?.getItemAt(0)?.uri == uri
                    mimePng = clipboard.primaryClipDescription?.hasMimeType("image/png") == true
                }
                val detail = mapOf("focused" to true, "uri_equal" to uriEqual, "mime_png" to mimePng)
                record("P08", if (uriEqual && mimePng) Outcome.VERIFIED else Outcome.REFUTED, detail)
            }
        } catch (e: Throwable) {
            record("P08", Outcome.REFUTED, mapOf("error" to e.javaClass.simpleName))
        }
    }
}
