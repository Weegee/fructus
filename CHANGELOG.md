# Changelog

## Unreleased

- New start view: choose a photo or open a file, or continue the last draft.
- New editor: 15 sliders and Auto with − and + for single steps, undo, redo, compare and reset.
- New Filter tab: a row of 14 looks with a strength slider below the photo; "None" takes the filter off, undo and compare work as for the sliders.
- All sliders change the image. Sharpness scales with the size of the photo and Vignette follows the crop, so the preview looks like the saved photo; the local sliders keep colours, so saturated colours no longer turn white or grey.
- The draft keeps the whole history and survives closing the app; in landscape the controls sit right of the image.
- Open images from galleries, file managers and the screenshot preview ("Edit", "Open with", "Share").
- "Done" opens a sheet: save as a copy in Pictures/Fructus, replace the original, share, or copy to the clipboard. Screenshots can be copied and moved to the trash in one step.
- "Format and size" offers a smaller file, keeps or drops HDR and can remove the location.
- New crop area: rotate by 90°, mirror, straighten up to 45° and crop with a frame, free or in a fixed aspect ratio (original, square, 4:3, 3:2, 16:9, 5:4, 7:5, portrait or landscape). HDR photos keep their HDR.
- Edited photos with a wide colour profile (Display P3, as Pixel cameras take) keep their colours when saved; they no longer look oversaturated.
- Faster preview: sliders update the photo without waiting, and turning or mirroring plays a short animation instead of a stretched picture. The editor asks for the display's highest refresh rate.

## 20261130.01 (2026-11-30)

First development build. There is nothing to install for users yet.

- The project builds with `make build`: app, core modules and a native stub.
- A device probe measures on the phone what the editor will rely on: formats, gainmap, GPU, colour profiles, clipboard and grants.
- CI builds, tests and lints every push to `master`.
