// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import de.wg.fructus.core.edit.SourceKind
import de.wg.fructus.core.io.IncomingIntent.ACTION_EDIT
import de.wg.fructus.core.io.IncomingIntent.ACTION_SEND
import de.wg.fructus.core.io.IncomingIntent.ACTION_VIEW
import de.wg.fructus.core.io.IncomingIntent.FLAG_PERSISTABLE
import de.wg.fructus.core.io.IncomingIntent.FLAG_READ
import de.wg.fructus.core.io.IncomingIntent.FLAG_WRITE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingTest {
    private val own = "de.wg.fructus.files"
    private val media = "content://media/external/images/media/1000012345"

    private fun parse(
        action: String?,
        type: String? = "image/*",
        data: String? = null,
        stream: String? = null,
        clip: List<String> = emptyList(),
        flags: Int = FLAG_READ,
    ) = IncomingIntent.parse(action, type, data, stream, clip, flags, own)

    @Test
    fun avesEditGivesReadOnly() {
        // PLAN 8.1: Aves "Edit" retries without the write flag after a SecurityException.
        val i = parse(ACTION_EDIT, "image/jpeg", data = media)!!
        assertEquals(Incoming(media, Via.EDIT, read = true, write = false, persistable = false), i)
    }

    @Test
    fun screenshotPreviewEditGivesReadAndWrite() {
        val i = parse(ACTION_EDIT, "image/png", data = media, flags = FLAG_READ or FLAG_WRITE)!!
        assertTrue(i.write)
    }

    @Test
    fun sendTakesTheStreamOrElseClipData() {
        val ente = "content://io.ente.photos.flutter.share_provider/image/IMG_1.heic"
        assertEquals(ente, parse(ACTION_SEND, "image/heic", stream = ente)!!.uri)
        assertEquals(ente, parse(ACTION_SEND, "image/heic", clip = listOf(ente))!!.uri)
        // A SEND must not be redirected through its data URI.
        assertNull(parse(ACTION_SEND, data = media))
    }

    @Test
    fun viewFallsBackToClipData() {
        assertEquals(media, parse(ACTION_VIEW, clip = listOf(media))!!.uri)
        assertEquals(Via.VIEW, parse(ACTION_VIEW, data = media)!!.via)
    }

    @Test
    fun persistableFlagIsRead() {
        assertTrue(parse(ACTION_VIEW, data = media, flags = FLAG_READ or FLAG_PERSISTABLE)!!.persistable)
    }

    @Test
    fun refusesOtherActionsTypesAndSchemes() {
        assertNull(parse("android.intent.action.SEND_MULTIPLE", stream = media))
        assertNull(parse(null, data = media))
        assertNull(parse(ACTION_VIEW, "video/mp4", data = media))
        assertNull(parse(ACTION_VIEW, data = "file:///sdcard/DCIM/a.jpg"))
        assertNull(parse(ACTION_VIEW, data = "https://example.org/a.jpg"))
        assertNull(parse(ACTION_VIEW))
    }

    @Test
    fun missingTypeIsAccepted() {
        // Fructus detects the format from the bytes (PLAN 8.1).
        assertEquals(media, parse(ACTION_VIEW, type = null, data = media)!!.uri)
    }

    @Test
    fun refusesItsOwnProviderAndOddAuthorities() {
        assertNull(parse(ACTION_SEND, stream = "content://$own/share/a.jpg"))
        assertNull(parse(ACTION_VIEW, data = "content://user@media/external/images/media/1"))
        assertNull(parse(ACTION_VIEW, data = "content://media:80/external/images/media/1"))
        assertNull(parse(ACTION_VIEW, data = "content:///external/images/media/1"))
        // Android decodes %2E in the authority, so this would reach the own provider.
        assertFalse(IncomingIntent.isAccepted("content://${own.replace(".", "%2E")}/share/a.jpg", own))
    }

    @Test
    fun authorityAndPath() {
        assertEquals("media", IncomingIntent.authorityOf(media))
        assertEquals("media", IncomingIntent.authorityOf("CONTENT://media?x=1"))
        assertEquals("/external/images/media/1000012345", IncomingIntent.pathOf("$media?a=b#c"))
        assertEquals("", IncomingIntent.pathOf("content://media"))
    }

    @Test
    fun localPickerPhotosMapToTheirMediaStoreId() {
        val local = "com.android.providers.media.photopicker"
        // Verified on the test phone 2026-12-09 (probe P16).
        assertEquals(150388L, SourceKinds.localPickerMediaId("content://media/picker/0/$local/media/150388"))
        assertEquals(7L, SourceKinds.localPickerMediaId("content://media/picker_get_content/0/$local/media/7?x=1"))
        assertEquals(1L, SourceKinds.localPickerMediaId("content://$local/media/1"))
        // Cloud providers, odd ids and other URIs have no MediaStore id.
        assertNull(SourceKinds.localPickerMediaId("content://media/picker/0/com.example.cloudpicker/media/150388"))
        assertNull(SourceKinds.localPickerMediaId("content://media/picker/0/$local/media/abc"))
        assertNull(SourceKinds.localPickerMediaId("content://media/picker/0/$local/media/"))
        assertNull(SourceKinds.localPickerMediaId("content://media/external/images/media/1"))
        assertNull(SourceKinds.localPickerMediaId("content://com.android.externalstorage.documents/document/1"))
    }

    @Test
    fun sourceKinds() {
        assertEquals(SourceKind.MEDIA_STORE, SourceKinds.of(media, isDocument = false))
        assertEquals(SourceKind.PICKER, SourceKinds.of("content://media/picker/0/com.android.providers.media.photopicker/media/1", false))
        assertEquals(SourceKind.PICKER, SourceKinds.of("content://media/picker_get_content/0/x/media/1", false))
        assertEquals(SourceKind.PICKER, SourceKinds.of("content://com.android.providers.media.photopicker/media/1", false))
        assertEquals(SourceKind.DOCUMENT, SourceKinds.of("content://com.android.externalstorage.documents/document/primary%3AA.jpg", true))
        assertEquals(SourceKind.OTHER, SourceKinds.of("content://io.ente.photos.flutter.share_provider/image/a.jpg", false))
        assertEquals(SourceKind.OTHER, SourceKinds.of("file:///a.jpg", false))
    }

    @Test
    fun screenshotsAreMediaStoreItemsInAScreenshotFolder() {
        val m = SourceKind.MEDIA_STORE
        assertTrue(SourceKinds.isScreenshot(m, "Pictures/Screenshots/", "Screenshot_20261130-120000.png"))
        assertTrue(SourceKinds.isScreenshot(m, "DCIM/Screenshots", null))
        assertTrue(SourceKinds.isScreenshot(m, "pictures/screenshots/", null))
        assertFalse(SourceKinds.isScreenshot(m, "Pictures/Screenshots/Old/", null))
        assertFalse(SourceKinds.isScreenshot(m, "DCIM/Camera/", "Screenshot_x.png"))
        assertTrue(SourceKinds.isScreenshot(m, null, "Screenshot_20261130-120000.png"))
        assertFalse(SourceKinds.isScreenshot(SourceKind.OTHER, "Pictures/Screenshots/", "Screenshot_1.png"))
    }
}
