# Changelog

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
- No permissions, no network, no account, no analytics.

## 20261130.01 (2026-11-30)

First development build. There is nothing to install for users yet.

- The project builds with `make build`: app, core modules and a native stub.
- A device probe measures on the phone what the editor will rely on: formats, gainmap, GPU, colour profiles, clipboard and grants.
- CI builds, tests and lints every push to `master`.
