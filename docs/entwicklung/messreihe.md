# Measurement series on the iPhone

Edit 80 synthetic test images by hand in the Photos app of the iPhone 15 Pro and bring the results back to the PC. The pairs give the slider curves, the order of operations and the working colour space of the iOS editor (milestone M3, item 10.4-10). Everything the series teaches is inferred, not documented by Apple.

- **Time:** about 60 min of editing, plus about 25 min for upload and export.
- **You need:** the PC, the iPhone with iOS 18 or 26, a browser on both, an iCloud account.
- **Slider names** appear as on the iPhone: English (German). Labels in iOS 26 may differ.

## Steps

1. Write the images on the PC. The folder stays outside the repository.

   ```sh
   python3 -I bench/messreihe/testbilder.py ~/Bilder/fructus-messreihe/images
   ```

   Result: 80 JPEGs in `images/`, four base images in `base/`, `manifest.json`. Check: `Wrote 80 series images`.

2. Upload all 80 files in `images/` at icloud.com → Photos → upload button. Upload `base/` too if you want to keep a clean copy of the originals on the phone (optional).
3. On the iPhone open Photos → Library and wait until all 80 images are there. Select them, then ⋯ → Add to Album → New Album → `messreihe`.
4. In Settings → Photos turn on iCloud Photos. For the photo transfer over a cable (alternative in step 9) set Transfer to Mac or PC → Keep Originals.
5. Edit block A: 60 images, one slider value per image. Work through the table in "Edit list", one slider after the other. Each image shows its own task in the top left, for example `A07  EXP +50`.
6. Edit blocks B, C and D: 20 images, same method. B has two sliders per image, set in the order shown.
7. Optional, block E: apply 5 edits to 2 own photos with Copy Edits and Paste Edits (see "Own photos").
8. Export in batches of 20 images from the album: Select → Share → Options → turn on All Photos Data → Save to Files → folder `messreihe-export` (new folder per batch: `A1`, `A2`, `A3`, `BC`, `DE`).
9. Bring the batches to the PC into `~/Bilder/fructus-messreihe/export/`, then check that each batch holds a `.AAE` file per edited image.

Done when `export/` holds 80 edited images with their `.AAE` files. Tell the main session where the folder is; see "Send back".

## Edit one image

Photos → image → **Edit** → **Adjust** tab (dial icon) → swipe the icon strip to the slider → drag until the number reads the target → **Done**.

- Reach the target to ±1. At −100 and +100 drag to the end of the dial. The exact value is also stored in the `.AAE` file (NOT VERIFIED).
- To correct by one step: turn on VoiceOver (Settings → Accessibility → VoiceOver), select the slider and swipe up or down; each swipe moves it by 1 (checked 2026-11-30 by the main session, not by this guide).
- Do not touch other sliders, Auto, filters or crop. Do not press **Revert**.
- A filter task (block D): **Edit** → **Filters** tab → pick the filter → leave the intensity at its default → **Done**.
- Check progress in the album: Filter → Edited lists what is done.

## Edit list

Tick each row on paper or in a notes app; the phone cannot tick this file. Missing images show up on the PC, because every image carries its ID.

### Block A: sliders on `master` (60 images)

| IDs | Slider | Values |
| --- | --- | --- |
| A01–A04 | Exposure (Belichtung) | −100, −50, +50, +100 |
| A05–A08 | Brilliance (Brillanz) | −100, −50, +50, +100 |
| A09–A12 | Highlights (Glanzlichter) | −100, −50, +50, +100 |
| A13–A16 | Shadows (Schatten) | −100, −50, +50, +100 |
| A17–A20 | Contrast (Kontrast) | −100, −50, +50, +100 |
| A21–A24 | Brightness (Helligkeit) | −100, −50, +50, +100 |
| A25–A28 | Black Point (Schwarzpunkt) | −100, −50, +50, +100 |
| A29–A32 | Saturation (Sättigung) | −100, −50, +50, +100 |
| A33–A36 | Vibrance (Lebendigkeit) | −100, −50, +50, +100 |
| A37–A40 | Warmth (Wärme) | −100, −50, +50, +100 |
| A41–A44 | Tint (Farbton) | −100, −50, +50, +100 |
| A45–A48 | Sharpness (Schärfe) | 25, 50, 75, 100 |
| A49–A52 | Definition (Auflösung in the screen recording) | 25, 50, 75, 100 |
| A53–A56 | Noise Reduction (Störungen reduzieren) | 25, 50, 75, 100 |
| A57–A60 | Vignette (Vignette) | −100, −50, +50, +100 |

### Block B: two sliders, order of operations (8 images)

Set the first slider, then the second.

| ID | First | Second |
| --- | --- | --- |
| B1 | Exposure +50 | Contrast +50 |
| B2 | Contrast +50 | Exposure +50 |
| B3 | Exposure +50 | Black Point +50 |
| B4 | Brightness +50 | Contrast +50 |
| B5 | Contrast +50 | Saturation +50 |
| B6 | Warmth +50 | Saturation +50 |
| B7 | Saturation +50 | Vibrance +50 |
| B8 | Exposure +50 | Warmth +50 |

B1 and B2 are the same pair in both orders: if the results differ, the set order matters.

### Block C: colour space, Display P3 copy of `master` (3 images)

| ID | Slider |
| --- | --- |
| C1 | Saturation +50 |
| C2 | Exposure +50 |
| C3 | Contrast +50 |

### Block D: filters on the HaldCLUT (9 images)

D01 Vivid (Lebhaft), D02 Vivid Warm (Lebhaft warm), D03 Vivid Cool (Lebhaft kühl), D04 Dramatic (Dramatisch), D05 Dramatic Warm (Dramatisch warm), D06 Dramatic Cool (Dramatisch kühl), D07 Mono, D08 Silvertone (Tonwert), D09 Noir. The German filter names are NOT VERIFIED; the IDs are what counts.

## Own photos

Real photos check that the synthetic results carry over. Photos stay on the PC outside the repository, never in it.

1. Pick 2 own photos: one with skin, one with sky or backlight.
2. Duplicate each photo 5 times: select the photo → ⋯ → Duplicate. Duplicating several selected photos at once works too (NOT VERIFIED).
3. After you finish a master image from the table below, open it → ⋯ → **Copy Edits**, open a duplicate → ⋯ → **Paste Edits**.

| Edit | Master image to copy from |
| --- | --- |
| Brilliance +50 | A07 |
| Highlights −50 | A10 |
| Shadows +50 | A15 |
| Definition +50 | A50 |
| Vibrance +50 | A35 |

Paste each edit onto one duplicate of each photo. The `.AAE` file of the duplicate records which edit it holds.

## Plan in numbers

| Block | Images | Edits | Estimate |
| --- | --- | --- | --- |
| A sliders | 60 | 60 | 40 min |
| B order | 8 | 16 slider moves | 8 min |
| C colour space | 3 | 3 | 2 min |
| D filters | 9 | 9 | 5 min |
| E own photos, optional | 10 | 10 pastes | 7 min |
| Upload, album, export, copy | | | about 25 min |

Total: 80 images, 90 with block E. About 62 min of editing, about 87 min with transfers. The estimates are not timed (NOT VERIFIED). Cut blocks D and E first if time runs short; A, B and C answer item 10.4-10.

## Why one image per value

- **One image carries every test.** The `master` image holds a 21-step wedge, a 64-step wedge, smooth ramps, a 24-patch colour chart, saturated patches, a HaldCLUT level 8, edge and halo targets, a dark and a bright region, noise patches and contrast steps. One edit per slider value is enough; no second image and no Copy Edits is needed for the series itself.
- **Global sliders** (Exposure, Contrast, Brightness, Black Point, Saturation, Vibrance, Warmth, Tint) read the HaldCLUT block, the wedge and the chart. If the grey diagonal of the HaldCLUT and the wedge disagree, the slider reacts to image content.
- **Local sliders** (Brilliance, Highlights, Shadows, Definition, Sharpness, Noise Reduction) read the edge targets, the regions and the noise patches. Vignette reads the flat grey background around the features.
- **Every edit starts from its own original**, so no result is stacked on another one.
- **The filters** run on a separate level 12 HaldCLUT (1728 × 1728 px, 144 nodes per channel) for a finer look-up table.

## Get the images onto the iPhone

| Way | Status |
| --- | --- |
| icloud.com → Photos → upload, with iCloud Photos on the iPhone | NOT VERIFIED: JPEG upload of 80 files at once and the time until they appear |
| A messenger, sent as files (not as images, which get recompressed), then **Save Image** | NOT VERIFIED: needs 80 sends; use it only for single missing images |
| A cloud app in Files (for example a Nextcloud app), then Select → Share → **Save Images** | NOT VERIFIED |

The PC has no Bluetooth and no AirDrop, and iCloud.com cannot edit.

## Get the results back

| Way | Keeps the edit | Keeps the `.AAE` | Status |
| --- | --- | --- | --- |
| Share → Options → All Photos Data → Save to Files, then zip in Files and download at icloud.com → iCloud Drive | yes, as `IMG_Exxxx.JPG` | yes, as `IMG_xxxx.AAE` | NOT VERIFIED: option wording in iOS 18 and 26, folder download as zip |
| icloud.com → Photos → select → download | probably the edited version | probably not | NOT VERIFIED |
| USB-C cable to the PC, then read `DCIM/` on the phone with `ifuse` | yes | yes, next to the photo | NOT VERIFIED: `ifuse` is in the Arch repository but not installed here, installing it needs your approval |

Use the first way. Without the `.AAE` files the exact slider values are lost and only the ID labels remain.

## Name and sort

- Keep the exported file names. Do not rename anything: the reader matches each result to its original by the ID mark in the top strip, not by name.
- Folders in `~/Bilder/fructus-messreihe/`: `images/` (the generated originals), `export/A1` … `export/DE` (one folder per batch), `photos/` (your own photos and their results, block E).

## Send back

Tell the main session when `export/` is complete. Add these four points:

1. The path `~/Bilder/fructus-messreihe/`.
2. The iOS version (Settings → General → About).
3. The IDs you skipped or could not set exactly.
4. Whether you used VoiceOver.

## If something goes wrong

| If | Then |
| --- | --- |
| An image is missing in Photos after the upload | Wait a few minutes, then upload that file again. |
| A slider overshoots | Drag back slowly, or use VoiceOver for single steps. |
| You edited the wrong image | Open it → Edit → **Revert** → Revert to Original, then edit it again. |
| An image shows the wrong value on export | Note its ID under "skipped" in the report; do not repeat the whole block. |
| An export batch has no `.AAE` files | Turn on All Photos Data in Options and export that batch again. |

## See also

- `bench/messreihe/testbilder.py --help`: image generator and `--list` for the edit list as text.
- `docs/entwicklung/rendering.md`: the render chain the results are compared with.
