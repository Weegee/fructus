# Settings decision

Status 2026-12-25: quality is freely selectable and language is chosen in the app. built for 0.6.0. The settings page held the Auto style until 0.5; Auto has one look now
([auto.md](auto.md)), and the page serves the export instead.

A setting has to pass three questions: does someone want the same answer for nearly every photo, does it save a step
often, and is it impossible to guess? The sheet **Format and size** stays the place for one photo; the page only sets
what it starts with.

| Setting | Preset | Why |
| --- | --- | --- |
| Folder for copies: Pictures/Fructus or DCIM/Camera | Pictures/Fructus | An album of its own keeps edits apart; beside the camera photos they are in the same timeline and folder. Nobody can guess which is wanted. Android allows both without a permission. |
| Quality: the slider from 1 to 100, with the presets Optimal and Smaller (80) | Optimal | Who always wants small files had to open the sheet and choose for each photo. How small is small enough differs. |
| Remove location | off | Holds for saving, sharing, copying and replacing. A privacy habit that is easily forgotten once; keeping the location is what a photo app is expected to do. |
| Language: system default, English, Deutsch | system default | The same choice as in Android's settings, where it is hard to find. |
| Tour | | The way back to the introduction. |

The page names the folders by what they are for; the path stands below. "Remove location" leaves a photo that names no
place untouched, and with it on, replacing a photo whose location Android hides needs no access to locations.

A choice in the sheet ends with the photo. Before 0.6 it lasted until the app was closed, so a photo could be exported
small because the one before was.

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
- **Any folder, or the folder of the original**: needs a permission or a file picker for each save.
- **File name**: a copy keeps the name of the photo, and Android adds " (1)" when it is taken; nobody asked for another.
- **Remove all metadata**: would be a new feature of the export, not a preset for one that exists.
- **Theme**: Android sets it.
- **Auto when a photo opens**: changes photos nobody asked to change; Auto is one tap.
- **Remember the last filter**: the same, and a filter depends on the photo.
- **How long a draft is kept**: 7 days fit; a number to choose helps nobody decide.
- **Version and licence**: Android's app info shows the version, the README the rest.
