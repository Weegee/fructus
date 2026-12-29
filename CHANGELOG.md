# Changelog

## Unreleased

- New: a **debug log**, on from the start, helps to find errors. It stays on your phone; in the settings you can turn it off, save, share or delete it, and private data is hidden in it. [More](docs/debug-log.md).
- Changed: the app icon follows light and dark, if your launcher does: dark mark on pink, or pink mark on dark.
- Changed: **Sharpness** brings out fine detail in photos a little less, closer to the iPhone.

## 0.7.1 (2026-12-26)

- The app icon follows light and dark, if your launcher does.

## 0.7.0 (2026-12-25)

- New in the settings: **Save copies to** takes any folder you pick. Pictures/Fructus stays the preset; a phone that saved to DCIM/Camera keeps doing so. If the folder is gone, the copy goes to Pictures/Fructus and Fructus says so.
- New: the **Quality** slider is always there, in the settings and under **Format and size**. **Optimal** and **Smaller** are presets on it.
- New in the settings: **Language** (system default, English, Deutsch).

## 0.6.1 (2026-12-24)

- Fixed: the looks under **Filters** stayed grey after you left the app and came back.
- Changed: with **Noise** or **Athletic** on, a slider that acts after them no longer makes the preview work them out again on every step. The pictures stay the same.
- Changed: going back to a choice under **Format and size** uses the file that is already there.
- Changed: the app is smaller, about 3 MB instead of 8 MB.

## 0.6.0 (2026-12-24)

- Changed: **Auto** has one look again, the one that was called **Rich**. The choice of a style is gone.
- New: the filter **Bright**. It works out light and colour for each photo and gives what the **Bright** style of Auto gave; **Strength** makes it weaker.
- Fixed: **Athletic** no longer adds its light and colour on top of **Auto**. While **Athletic** or **Bright** is on, it takes the place of Auto; what you set by hand stays. In drafts from older versions every slider counts as set by hand.
- New in the settings: the folder for copies (**Pictures/Fructus** or **DCIM/Camera**), the quality every export starts with, and **Remove location** for every photo.
- Changed: what you pick under **Format and size** now holds for that photo only.

## 0.5.1 (2026-12-24)

- **Compare** now works with a keyboard: **Tab** reaches it, **Space** or **Enter** shows the original; press again to return to your edit.

## 0.5.0 (2026-12-23)

- New: a short tour shows the main controls the first time you edit a photo, and once after this update. See it again under **Settings** > **Tour**.

## 0.4.0 (2026-12-23)

- New: **Auto** has two styles, **Rich** (preset) and **Bright**. Long-press **Auto** or tap the gear at the top to choose; the choice holds for every photo.
- In a blind test on 24 photos **Rich** was a favourite 15 times, **Bright** 10 times and the untouched photo 6 times.
- Changed: the **Athletic** filter now sets light and colour for each photo, so photos you already edited with it look different.

## 0.3.0 (2026-12-22)

- Changed: **Auto** now brightens the mid tones and strengthens the colours a little. Before, it often made photos darker. It also sets Contrast and Warmth, so it replaces values you set there by hand.
- In a blind test on 24 photos the new **Auto** was a favourite 6 times and the old one never, but the untouched photo 10 times. If you prefer your photo as it was, tap **Undo**.
- Version numbers are now MAJOR.MINOR.PATCH: 20261130.01 to 20261209.01 count as the 0.1.x series, 20261216.01 as 0.2.0.
- Obtainium does not offer this update by itself, because it takes 0.3.0 for an older version: open Fructus in Obtainium and tap **Update** once.

## 20261216.01 (2026-12-16)

- New: **Auto** on the Adjust tab sets light and colour for the photo in one tap; every slider stays adjustable and Undo takes it back.
- Messages in the editor now appear at the foot of the photo, so they no longer cover the slider.
- The app icon now shows the pink mark on a dark background.

## 20261209.01 (2026-12-09)

- A photo opened from Google Photos, for example from the Pixel Camera preview with "Edit with", now opens: Fructus asks once for access to photos. If you refuse, the message now says that the other app gives no access and offers a button to choose the photo instead.
- After "Replace original", the message with Undo now stays until your next action or until you close it, instead of disappearing after a few seconds.
- A photo opened from the photo picker can now replace the original too, after one prompt from Android. Photos that are only in the cloud still can't be replaced; the line under the button says so.

## 20261207.02 (2026-12-07)

- Replacing a photo whose location Android hides now works: Fructus explains why and asks once for the location access of Android, then replaces the photo and keeps its location. Copies keep the location too once the access is allowed.
- Fructus now requests one permission, the location of photos, and only when you replace such a photo. Everything else stays as before: no network, no account, no analytics.
- Dragging Exposure, Black Point, Warmth or Tint with Shadows, Brilliance or Definition set refreshes the local analysis less often, so the preview keeps up better.
- The test of the frame times can run on a phone that has the signed release installed.

## 20261207.01 (2026-12-07)

- The preview no longer stays a grey area when you come back to Fructus from another app.

## 20261201.02 (2026-12-01)

First release.

- Open a photo from the picker, a file or another app; JPEG, PNG, WebP and HEIC up to 120 megapixels.
- Adjust with 15 sliders, with undo, redo, compare and reset; apply one of 14 filters with a strength slider. The preview follows without waiting, and turning or mirroring animates.
- Crop with a frame or a fixed aspect ratio, rotate by 90°, mirror and straighten up to 45°.
- Save a copy to Pictures/Fructus, replace the original, share, or copy to the clipboard; screenshots can be copied and trashed in one step.
- "Optimal" never makes the file larger than the original; "Smaller", HDR and removing the location are in "Format and size".
- Photos in Display P3 and HDR photos keep their colours and their HDR.
- Your edits stay as a draft for 7 days, and **Discard draft** deletes them and the private copy at once.
- Clear messages for photos that are damaged, too large or in an unsupported format, and for a full phone or too little memory.
- No permissions, no network, no account, no analytics. (Since 20261207.02 one permission, the location of photos, asked for only when you replace such a photo.)

## 20261130.01 (2026-11-30)

First development build. There is nothing to install for users yet.

- The project builds with `make build`: app, core modules and a native stub.
- A device probe measures on the phone what the editor will rely on: formats, gainmap, GPU, colour profiles, clipboard and grants.
- CI builds, tests and lints every push to `master`.
