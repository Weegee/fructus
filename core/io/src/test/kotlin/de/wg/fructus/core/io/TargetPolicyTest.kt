// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import de.wg.fructus.core.edit.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T-ORIG-3: the decision table of "Replace original" and "Delete screenshot". */
class TargetPolicyTest {
    private fun state(
        kind: SourceKind,
        write: Boolean = false,
        persisted: Boolean = false,
        exists: Boolean? = true,
        sameFormat: Boolean = true,
        screenshot: Boolean = false,
    ) = SourceState(kind, write, persisted, exists, sameFormat, screenshot)

    private fun blocked(reason: Blocked) = SourceAction.Unavailable(reason)

    @Test
    fun replaceTable() {
        val cases = listOf(
            // Screenshot preview "Edit" or "Share": read and write (10.4-6).
            state(SourceKind.MEDIA_STORE, write = true) to SourceAction.Direct,
            // Aves "Edit", "Open with", "Share": read only, one system prompt (M1-REPLACE).
            state(SourceKind.MEDIA_STORE) to SourceAction.AfterPrompt,
            // After the process ended the grant is gone; MediaStore still prompts.
            state(SourceKind.MEDIA_STORE, exists = null) to SourceAction.AfterPrompt,
            state(SourceKind.DOCUMENT, write = true, persisted = true) to SourceAction.Direct,
            state(SourceKind.DOCUMENT, persisted = true) to blocked(Blocked.PERMISSION_LOST),
            state(SourceKind.DOCUMENT) to blocked(Blocked.NO_WRITE_ACCESS),
            // Photo picker: a photo on the device is replaced through its MediaStore item, one prompt (probe P16).
            state(SourceKind.PICKER).copy(pickerLocal = true) to SourceAction.AfterPrompt,
            state(SourceKind.PICKER, write = true).copy(pickerLocal = true) to SourceAction.Direct,
            // A cloud photo has no file on the device.
            state(SourceKind.PICKER) to blocked(Blocked.CLOUD_PICKER),
            state(SourceKind.PICKER, write = true) to blocked(Blocked.CLOUD_PICKER),
            // Ente's FileProvider: read only, no prompt exists (PLAN 8.2).
            state(SourceKind.OTHER) to blocked(Blocked.NO_WRITE_ACCESS),
            state(SourceKind.OTHER, write = true) to SourceAction.Direct,
            // HEIF is saved as JPEG.
            state(SourceKind.MEDIA_STORE, write = true, sameFormat = false) to blocked(Blocked.FORMAT_CHANGES),
            state(SourceKind.DOCUMENT, write = true, persisted = true, exists = false) to blocked(Blocked.SOURCE_GONE),
            state(SourceKind.MEDIA_STORE, exists = false, sameFormat = false) to blocked(Blocked.SOURCE_GONE),
            // MediaStore zeroed the GPS values: writing back would erase the location, so Fructus asks for the access once.
            state(SourceKind.MEDIA_STORE, write = true).copy(locationHidden = true) to SourceAction.AskLocation,
            state(SourceKind.MEDIA_STORE).copy(locationHidden = true) to SourceAction.AskLocation,
            state(SourceKind.DOCUMENT, write = true, persisted = true).copy(locationHidden = true) to SourceAction.AskLocation,
            // With the access the location is hidden for good (a photo at 0, 0, say): locked.
            state(SourceKind.MEDIA_STORE).copy(locationHidden = true, locationAccess = true) to blocked(Blocked.LOCATION_HIDDEN),
            // Asking is pointless when replacing cannot work anyway.
            state(SourceKind.PICKER).copy(locationHidden = true) to blocked(Blocked.CLOUD_PICKER),
            state(SourceKind.PICKER).copy(locationHidden = true, pickerLocal = true) to SourceAction.AskLocation,
            state(SourceKind.OTHER).copy(locationHidden = true) to blocked(Blocked.NO_WRITE_ACCESS),
        )
        for ((s, expected) in cases) assertEquals(s.toString(), expected, TargetPolicy.replace(s))
    }

    @Test
    fun trashTable() {
        assertEquals(SourceAction.Direct, TargetPolicy.trash(state(SourceKind.MEDIA_STORE, write = true)))
        assertEquals(SourceAction.AfterPrompt, TargetPolicy.trash(state(SourceKind.MEDIA_STORE)))
        assertEquals(blocked(Blocked.NOT_IN_MEDIA_STORE), TargetPolicy.trash(state(SourceKind.DOCUMENT, write = true)))
        assertEquals(blocked(Blocked.SOURCE_GONE), TargetPolicy.trash(state(SourceKind.MEDIA_STORE, exists = false)))
        // HEIF does not matter for the trash.
        assertEquals(SourceAction.Direct, TargetPolicy.trash(state(SourceKind.MEDIA_STORE, write = true, sameFormat = false)))
    }

    @Test
    fun copyAndDeleteOnlyForScreenshotsThatCanGoToTheTrash() {
        assertTrue(TargetPolicy.offersCopyAndDelete(state(SourceKind.MEDIA_STORE, write = true, screenshot = true)))
        assertTrue(TargetPolicy.offersCopyAndDelete(state(SourceKind.MEDIA_STORE, screenshot = true)))
        assertFalse(TargetPolicy.offersCopyAndDelete(state(SourceKind.MEDIA_STORE, write = true)))
        assertFalse(TargetPolicy.offersCopyAndDelete(state(SourceKind.MEDIA_STORE, screenshot = true, exists = false)))
    }
}
