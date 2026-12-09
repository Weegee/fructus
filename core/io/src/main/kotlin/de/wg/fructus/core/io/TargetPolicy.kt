// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.io

import de.wg.fructus.core.edit.SourceKind

/** What is known about the source at the moment the export sheet opens. */
data class SourceState(
    val kind: SourceKind,
    /** `checkUriPermission(..., FLAG_GRANT_WRITE_URI_PERMISSION)` right now, not at receipt. */
    val writeGrant: Boolean,
    /** Fructus took a persistable grant at receipt (storage access framework). */
    val persisted: Boolean,
    /** The source can still be found: true, false, or null when Fructus cannot ask. */
    val exists: Boolean?,
    /** The export keeps the source format; false for HEIF, which is saved as JPEG. */
    val sameFormat: Boolean,
    val screenshot: Boolean = false,
    /** Android hid the location in the bytes Fructus got; writing them back would erase it. */
    val locationHidden: Boolean = false,
    /** Fructus holds ACCESS_MEDIA_LOCATION; a hidden location then cannot be got by asking again. */
    val locationAccess: Boolean = false,
    /** A photo picker photo that is on the device, so it has a MediaStore item ([SourceKinds.localPickerMediaId]). */
    val pickerLocal: Boolean = false,
)

/** Why "Replace original" or "Delete screenshot" is not available. */
enum class Blocked {
    /** HEIF sources are saved as JPEG; replacing would change the format behind the name. */
    FORMAT_CHANGES,

    /** A cloud photo from the photo picker: it has no file on the device to replace. */
    CLOUD_PICKER,

    /** The sending app gave no write access and Android has no prompt for its files. */
    NO_WRITE_ACCESS,

    /** The persisted grant no longer works: revoked, or the file was deleted (Android cannot tell them apart without access). */
    PERMISSION_LOST,

    /** The source was deleted or moved (T-PERM-1). */
    SOURCE_GONE,

    /** Only MediaStore items can go to the trash. */
    NOT_IN_MEDIA_STORE,

    /** Android hid the photo's location from Fructus although it may read it; replacing would erase it. */
    LOCATION_HIDDEN,
}

/** How an action on the source runs. */
sealed interface SourceAction {
    /** Fructus may write or trash right away (write grant). */
    data object Direct : SourceAction

    /** Android asks once (`MediaStore.createWriteRequest`, `createTrashRequest`). */
    data object AfterPrompt : SourceAction

    /** Android hid the location: Fructus explains and asks for ACCESS_MEDIA_LOCATION once, then replaces. */
    data object AskLocation : SourceAction

    data class Unavailable(val reason: Blocked) : SourceAction
}

/** The decision table of the export sheet (T-ORIG-3, PLAN 8.3). */
object TargetPolicy {
    /** "Replace original". */
    fun replace(s: SourceState): SourceAction {
        if (s.exists == false) return SourceAction.Unavailable(Blocked.SOURCE_GONE)
        if (!s.sameFormat) return SourceAction.Unavailable(Blocked.FORMAT_CHANGES)
        val way = when {
            s.kind == SourceKind.PICKER && !s.pickerLocal -> SourceAction.Unavailable(Blocked.CLOUD_PICKER)
            s.writeGrant -> SourceAction.Direct
            // A local picker photo is replaced through its MediaStore item, with the same one prompt.
            s.kind == SourceKind.MEDIA_STORE || s.kind == SourceKind.PICKER -> SourceAction.AfterPrompt
            s.persisted -> SourceAction.Unavailable(Blocked.PERMISSION_LOST)
            else -> SourceAction.Unavailable(Blocked.NO_WRITE_ACCESS)
        }
        // Writing the bytes Android gave us would erase the location; only worth asking when replacing is possible at all.
        if (s.locationHidden && way !is SourceAction.Unavailable) {
            return if (s.locationAccess) SourceAction.Unavailable(Blocked.LOCATION_HIDDEN) else SourceAction.AskLocation
        }
        return way
    }

    /** "Delete screenshot": moves it to the trash; it can be restored from there. */
    fun trash(s: SourceState): SourceAction {
        if (s.exists == false) return SourceAction.Unavailable(Blocked.SOURCE_GONE)
        if (s.kind != SourceKind.MEDIA_STORE) return SourceAction.Unavailable(Blocked.NOT_IN_MEDIA_STORE)
        // The screenshot preview's write grant allows the trash without a prompt (10.4-6).
        return if (s.writeGrant) SourceAction.Direct else SourceAction.AfterPrompt
    }

    /** Whether the sheet leads with "Copy and delete screenshot" (variant A, screenshot). */
    fun offersCopyAndDelete(s: SourceState): Boolean =
        s.screenshot && trash(s) !is SourceAction.Unavailable
}
