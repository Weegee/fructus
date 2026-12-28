# Settings decision

Status 2026-12-25: built for 0.7.0. The owner decided two points differently from 0.6.0: the folder for copies is
freely selectable, and so is the quality. Language is chosen in the app too. The settings page held the Auto style
until 0.5; Auto has one look now ([auto.md](auto.md)), and the page serves the export instead.

A setting has to pass three questions: does someone want the same answer for nearly every photo, does it save a step
often, and is it impossible to guess? The sheet **Format and size** stays the place for one photo; the page only sets
what it starts with.

| Setting | Preset | Why |
| --- | --- | --- |
| Save copies to: any folder from Android's folder picker | Pictures/Fructus | An album of its own keeps edits apart; where else they belong cannot be guessed. |
| Quality: the slider from 1 to 100, with the presets Optimal and Smaller (80) | Optimal | Who always wants small files had to open the sheet and choose for each photo. How small is small enough differs. |
| Remove location | off | Holds for saving, sharing, copying and replacing. A privacy habit that is easily forgotten once; keeping the location is what a photo app is expected to do. |
| Language: system default, English, Deutsch | system default | The same choice as in Android's settings, where it is hard to find. |
| Debug log | on | Asked for by the owner: a fault is found from what happened before it, so the log has to run already. Off stops all writing. |
| Hide private data | on | The log runs from the start, so it names no file and keeps no error message unless someone chooses that. |
| Tour | | The way back to the introduction. |

Save, share and delete the debug log are actions beside its two switches. All five sit at the end of the page, since
they are rarely needed.

"Remove location" leaves a photo that names no place untouched, and with it on, replacing a photo whose location
Android hides needs no access to locations.

A choice in the sheet ends with the photo. Before 0.6 it lasted until the app was closed, so a photo could be exported
small because the one before was.

## Folder for copies

- Pictures/Fructus is written through MediaStore. A picked folder is written through its documents provider
  (`DocumentsContract`), with the grant of `ACTION_OPEN_DOCUMENT_TREE`: no new permission. The grant of a folder that
  is no longer used is released.
- A folder that is gone, or whose access was revoked, must not lose the export: the copy goes to Pictures/Fructus,
  the message says so, and the settings show the folder as not available.
- The choice "With your camera photos" (DCIM/Camera) of 0.6 is gone, since the picker reaches that folder. A phone
  where it is stored keeps saving there through MediaStore until another folder is chosen.

## Quality

- **Optimal** keeps its meaning: lossless for PNG and WebP, visually lossless JPEG, never larger than the original.
  The slider then stands at the JPEG value behind it (97), for a lossless format at 100.
- **Smaller** sets 80.
- Any other value is used exactly, without the size limit of Optimal. A preset is marked only on its own value; 97 on
  a JPEG is Optimal again.

## Language

`LocaleManager.applicationLocales`, so that Android's settings and the app always agree; nothing is stored in the
app. The languages are listed once, in `res/xml/locales_config.xml`.

## Not built

- **Keep HDR as a preset**: turning it off for good takes quality away unnoticed; one tap in the sheet does it for a photo.
- **File format**: it follows the original, which is what the sheet says; another format has no task yet.
- **The folder of the original**: needs a permission or a file picker for each save.
- **File name**: a copy keeps the name of the photo, and Android adds " (1)" when it is taken; nobody asked for another.
- **Remove all metadata**: would be a new feature of the export, not a preset for one that exists.
- **Theme**: Android sets it.
- **Auto when a photo opens**: changes photos nobody asked to change; Auto is one tap.
- **Remember the last filter**: the same, and a filter depends on the photo.
- **How long a draft is kept**: 7 days fit; a number to choose helps nobody decide.
- **Version and licence**: Android's app info shows the version, the README the rest.
