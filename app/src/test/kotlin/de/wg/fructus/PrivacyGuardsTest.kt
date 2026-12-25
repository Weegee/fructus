// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Static guards for the privacy and offline rules (PLAN 7: T-OFF-1, T-OFF-2, T-SEC-1, T-GOS-1). They read the
 * sources, so they fail the moment someone adds a permission, a service, a network call or a Google library.
 * `tools/check-manifest.sh` checks the same on the built APK, where libraries add their own entries.
 */
class PrivacyGuardsTest {
    /** The repository root; unit tests run in the module folder. */
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    private fun xml(path: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(root, path))

    private fun Document.elements(tag: String): List<Element> =
        (0 until getElementsByTagName(tag).length).map { getElementsByTagName(tag).item(it) as Element }

    private val manifest by lazy { xml("app/src/main/AndroidManifest.xml") }
    private val androidNs = "http://schemas.android.com/apk/res/android"
    private fun Element.attr(name: String): String = getAttributeNS(androidNs, name)

    @Test
    fun theManifestRequestsOnlyPhotoPermissions() {
        // T-OFF-1 and T-OFF-2: no network, no storage. Images come through grants. The location permission reads the
        // location of a photo Android hid, and is asked for only when the person replaces such a photo (fq28jk). The two
        // photo permissions are asked for only when a gallery hands over a photo without a read grant (w43dzx); never
        // videos or audio.
        assertEquals(
            listOf(
                "android.permission.ACCESS_MEDIA_LOCATION",
                "android.permission.READ_MEDIA_IMAGES",
                "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            ),
            manifest.elements("uses-permission").map { it.attr("name") },
        )
        assertEquals(emptyList<String>(), manifest.elements("uses-permission-sdk-23").map { it.attr("name") })
    }

    @Test
    fun noBackgroundComponentsAndNoBackup() {
        // "Keine Hintergrundarbeit": no service, no receiver, no boot hook; backups would copy private photos to the cloud.
        assertTrue(manifest.elements("service").isEmpty())
        assertTrue(manifest.elements("receiver").isEmpty())
        assertEquals(1, manifest.elements("activity").size)
        val app = manifest.elements("application").single()
        assertEquals("false", app.attr("allowBackup"))
        assertEquals("", app.attr("usesCleartextTraffic"))
        assertEquals("", app.attr("networkSecurityConfig"))
        assertEquals("", app.attr("largeHeap"))
    }

    @Test
    fun onlyTheFileProviderSharesFilesAndOnlyFromTwoCacheFolders() {
        val provider = manifest.elements("provider").single()
        assertEquals("androidx.core.content.FileProvider", provider.attr("name"))
        assertEquals("false", provider.attr("exported"))
        assertEquals("true", provider.attr("grantUriPermissions"))
        val paths = xml("app/src/main/res/xml/file_paths.xml").documentElement
        val entries = (0 until paths.childNodes.length).mapNotNull { paths.childNodes.item(it) as? Element }
        assertEquals(listOf("cache-path:share/", "cache-path:clip/"), entries.map { it.tagName + ":" + it.getAttribute("path") })
    }

    @Test
    fun theActivityTakesOnlyContentImagesFromOtherApps() {
        val filters = manifest.elements("activity").single().getElementsByTagName("intent-filter")
        for (i in 0 until filters.length) {
            val filter = filters.item(i) as Element
            val data = filter.getElementsByTagName("data")
            for (d in 0 until data.length) {
                val e = data.item(d) as Element
                assertEquals("content", e.getAttributeNS(androidNs, "scheme").ifEmpty { "content" })
                assertTrue(e.getAttributeNS(androidNs, "mimeType").startsWith("image/"))
            }
        }
    }

    private fun sources(): List<File> =
        listOf("app/src/main", "core/codec/src/main", "core/edit/src/main", "core/io/src/main", "core/render/src/main")
            .flatMap { File(root, it).walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.toList() }

    @Test
    fun theSourcesHaveNoNetworkNoAnalyticsAndNoBroadStorageAccess() {
        val forbidden = listOf(
            "java.net.URL", "HttpURLConnection", "java.net.Socket", "okhttp", "retrofit", "WebView", "DownloadManager",
            "com.google.android.gms", "com.google.firebase", "crashlytics", "analytics", "Sentry", "Bugsnag",
            "permission.INTERNET", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE",
            "Environment.getExternalStorage",
            // MediaProvider sets the expiry of trashed items itself and ignores one from an app.
            "DATE_EXPIRES", "date_expires",
        )
        val hits = sources().flatMap { file ->
            file.readLines().withIndex().filter { (_, line) -> !line.trimStart().startsWith("*") && !line.trimStart().startsWith("/*") && !line.trimStart().startsWith("//") }
                .flatMap { (n, line) -> forbidden.filter { it.lowercase() in line.lowercase() }.map { "${file.relativeTo(root)}:${n + 1}: $it" } }
        }
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun theOnlyFolderAccessIsTheOnePickedForCopies() {
        // The folder picker grants one folder the person chose; it is used for the copies and nothing else.
        val pickers = sources().filter { "OpenDocumentTree" in it.readText() }.map { it.name }
        assertEquals(listOf("MainActivity.kt"), pickers)
    }

    @Test
    fun logLinesNeverCarryAnImageAddressOrName() {
        val hits = sources().flatMap { file ->
            file.readLines().withIndex().filter { (_, line) -> "Log." in line && Regex("""Log\.[a-z]\(""").containsMatchIn(line) }
                .filter { (_, line) -> Regex("""\$\{?(uri|source\.?name|sourceName|displayName|name)\b""").containsMatchIn(line) }
                .map { (n, _) -> "${file.relativeTo(root)}:${n + 1}" }
        }
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun noLibraryWithNetworkCodeOrGoogleServicesIsDeclared() {
        val catalog = File(root, "gradle/libs.versions.toml").readText().lowercase()
        for (word in listOf("gms", "firebase", "okhttp", "retrofit", "ktor", "volley", "coil", "glide", "picasso", "sentry", "crashlytics", "play-services")) {
            assertFalse("libs.versions.toml mentions $word", word in catalog)
        }
        val build = listOf("app", "core/codec", "core/edit", "core/io", "core/render").joinToString("\n") { File(root, "$it/build.gradle.kts").readText() }.lowercase()
        assertFalse("play-services" in build || "firebase" in build)
    }

    @Test
    fun releaseBuildKeepsTheExifTagReflection() {
        // R8 inlines the TAG_* constants; without this rule no EXIF tag would be copied to an export.
        val rules = File(root, "app/proguard-rules.pro").readText()
        assertTrue("TAG_*" in rules && "androidx.exifinterface.media.ExifInterface" in rules)
    }
}
