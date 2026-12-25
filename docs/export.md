# Save, share or copy

1. Tap **Done** in the editor. The sheet **Save and share** opens.
2. Check the line **Format and size**: it shows the format, the size and whether the location stays in the file.
3. Pick one action:
   - **Save as copy** writes a new file to Pictures/Fructus, or to the folder you chose in the settings. The original stays as it is.
   - **Share** sends the edited photo to another app.
   - **Copy to clipboard** lets you paste it into a chat or note.
   - **Replace original** overwrites the photo: see [replace-original.md](replace-original.md).

## Format and size

Tap **Format and size** to change how the file is made. What you change here holds for this photo.

- **Optimal** keeps the quality. The file is never larger than the original of the same format: if the first result would be larger, Fructus keeps the original bytes (when you changed nothing) or lowers the quality just enough, and says so. A PNG cannot get smaller without losing detail, so it may stay larger; the sheet tells you.
- **Smaller** sets the quality to 80.
- **Quality** is the slider below: from 1 (smallest file) to 100. It uses exactly the value you set, and the sheet shows the size. PNG is always saved lossless, so the slider is off.
- **Keep HDR** keeps the bright areas of an HDR photo glowing on HDR screens.
- **Remove location** deletes the place the photo was taken. Other metadata, such as the date and the camera, is kept.

Android hides the location of a photo from apps that have no location access, so a copy of such a photo has no location and the switch **Remove location** does not appear. Allow the access once, as described in [replace-original.md](replace-original.md); from then on Fructus sees the location of every photo you open, keeps it in copies and shows the switch.

HEIC photos are saved as JPEG, because Android cannot write HEIC.

## Choose where copies go and how every export starts

Tap the gear at the top of the editor. Each choice is kept at once and holds for every photo.

| Setting | Choices |
| --- | --- |
| **Save copies to** | Any folder, picked in Android's folder picker. Preset: Pictures/Fructus; **Use Pictures/Fructus** goes back to it |
| **Preset for Save and share** | **Optimal** (preset), **Smaller** or your own Quality; **Remove location** (off) |
| **Language** | **System default** (preset), **English** or **Deutsch**; Android's app settings show the same choice |

Android does not let an app use some folders, for example Download or the whole storage. If your folder is gone or
Fructus may no longer write to it, the copy goes to Pictures/Fructus, Fructus says so, and the settings show the folder
as not available. Tap **Save copies to** to pick it again.

**Remove location** also applies when you share, copy or replace the original. A photo that names no place stays as it is.

## When saving fails

| Message | What helps |
| --- | --- |
| Not enough memory to save this photo | Close other apps and try again. |
| Not enough free space | Free some space and try again. |
| The photo is too large for this phone to save | Crop it, or open a smaller version. |
| Couldn't create the image. Close this view and try again. | Close the sheet, then tap **Done** again. |
| Couldn't save the image. Try again. | Tap the button again. |
| The photo in the draft can't be read any more | Open it again from its app. |

Nothing partial is left behind: the unfinished file is deleted at the next start at the latest.

## Screenshots

For a screenshot opened from the screenshot preview, the first action is **Copy and delete screenshot**: the image goes to the clipboard and the screenshot to the trash, where Android keeps it for a while.
