# Measurement series on the iPhone

## How to read an image

Each image shows a code in the top left. The file name starts with it.

`A07_BRL+50` means: image A07, set **Brillanz** to +50, change nothing else.

| Code | Slider on the iPhone | English |
| --- | --- | --- |
| EXP | Belichtung | Exposure |
| BRL | Brillanz | Brilliance |
| HIG | Glanzlichter | Highlights |
| SHA | Schatten | Shadows |
| CON | Kontrast | Contrast |
| BRT | Helligkeit | Brightness |
| BLK | Schwarzpunkt | Black Point |
| SAT | Sättigung | Saturation |
| VIB | Lebendigkeit | Vibrance |
| WRM | Wärme | Warmth |
| TNT | Farbton | Tint |
| SHP | Schärfe | Sharpness |
| DEF | Auflösung | Definition |
| NRD | Störungen reduzieren | Noise Reduction |
| VIG | Vignette | Vignette |

| Code | Filter on the iPhone | English |
| --- | --- | --- |
| VIV | Strahlend | Vivid |
| VVW | Strahlend warm | Vivid Warm |
| VVC | Strahlend kalt | Vivid Cool |
| DRA | Dramatisch | Dramatic |
| DRW | Dramatisch warm | Dramatic Warm |
| DRC | Dramatisch kalt | Dramatic Cool |
| MON | S/W Mittel | Mono |
| SIL | Silbertöne | Silvertone |
| NOI | S/W Dunkel | Noir |

- **A:** one slider, one value. Example: `A07_BRL+50`.
- **B:** two sliders. Set the first, then the second. B01 and B02 are the same pair in reverse order on purpose.
- **C:** the same as A, but the image is Display P3. File names end in `_P3`.
- **D:** open the filter tab, pick the filter, leave the strength as it is.

Edit 80 synthetic test images by hand in the Photos app of the iPhone 15 Pro and send the results back. The pairs give the slider curves, the order of operations and the working colour space of the iOS editor (milestone M3, item 10.4-10). Everything the series teaches is inferred, not documented by Apple.

- **Time:** about 60 min of editing, plus 20 to 50 min for download, import and export (a guess, not timed).
- **You need:** the iPhone with iOS 18 or 26, the Peergos app or a browser on it, the Files app.
- **Labels** are the German ones from the iPhone (see the legend). Labels in iOS 26 may differ.
- **Every image** shows its task in the top left, for example `A07  EXP +50`. The code next to it is read by the PC.

## Bring the images to the iPhone

The PC has put `fructus-measurements.zip` into the Peergos folder `Temp`.

1. Open Peergos on the iPhone and go to `Temp`.
2. Download `fructus-measurements.zip` into Files.
3. In Files tap the zip once. It unpacks into a folder `fructus-measurements`.
4. Open `fructus-measurements` → `images`.
5. Tap **Select** (Auswählen) → **Select All** (Alle auswählen).
6. Tap Share, then **Save 80 Images** (80 Bilder sichern).
7. Open Photos → Recents. The 80 images are the newest.
8. Select them and tap ⋯ → **Add to Album** (Zu Album hinzufügen) → **New Album** (Neues Album) → `measurements`.

Check: the album `measurements` holds 80 images, A01 to D09. Wording of the Files and Photos menus: NOT VERIFIED.

## Edit one image

1. Open the image in the album.
2. Tap **Edit** (Bearbeiten).
3. Tap the **Adjust** tab (dial icon).
4. Swipe the icon strip to the slider whose code is on the image.
5. Drag the dial until the number reads the target.
6. Tap **Done** (Fertig).

- **Aim for ±1.** At −100 and +100 drag to the end of the dial. The exact value is also stored in the `.AAE` file (NOT VERIFIED).
- **Do not touch** other sliders, Auto, filters or crop. Do not tap **Revert**.
- **Block D (filters):** in step 3 tap the filter tab instead, pick the filter, leave the strength as it is.
- **Block B:** set the first slider, then the second, then tap Done.
- **Progress:** in the album, Filter → **Edited** lists what is done.

### Set a value exactly with VoiceOver

Dragging is fast but can miss by 1 or 2. VoiceOver moves a slider by exactly 1 per swipe (reported by an earlier check on 2026-11-30, not yet tried on the phone). Set up the quick switch once:

1. Open Settings → Accessibility → Accessibility Shortcut.
2. Tap **VoiceOver**.
3. Triple-click the side button to turn VoiceOver on or off.

To use it: tap the slider once to select it, then swipe up or down with one finger. Triple-click again when the value is right. The menu wording is NOT VERIFIED.

## Order of work

1. Block A, 60 images, about 40 min.
2. Block B, 8 images, about 8 min.
3. Block C, 3 images, about 2 min.
4. Block D, 9 images, about 5 min.
5. Block E, optional: 10 pastes onto 2 own photos, about 7 min.

If time runs short, drop E first, then D. A, B and C answer item 10.4-10. Edit blocks in any order and pauses are fine; the edits stay in Photos.

## Send the results back

1. Open the album `measurements` in Photos.
2. Tap **Select** and tap the images of one batch (table below).
3. Tap Share, then **Options** (top of the share sheet) and turn on **All Photos Data**.
4. Tap **Save to Files** (In Dateien sichern).
5. Pick a folder `measurements-results`, create a subfolder named like the batch (`A1`) and tap **Save**.
6. Repeat steps 2 to 5 for the other batches.
7. In Files long-press `measurements-results` → **Compress** (Komprimieren).
8. Upload `measurements-results.zip` to Peergos `Temp` in the browser or in the Peergos app.
9. Tell Claude in the chat that the upload is done.

The zip then appears in the Peergos sync folder `Temp` on the PC. Wording of Options and All Photos Data in iOS 18 and 26, and the upload from Files to Peergos: NOT VERIFIED.

| Batch | Images | Count |
| --- | --- | --- |
| A1 | A01–A20 | 20 |
| A2 | A21–A40 | 20 |
| A3 | A41–A60 | 20 |
| BCD | B01–B08, C01–C03, D01–D09 | 20 |
| E, optional | the 10 own-photo duplicates, in a folder `E` | 10 |

A1 to BCD add up to 80 images. If the album is not sorted by ID, pick by the ID printed on each thumbnail (NOT VERIFIED that it stays readable).

When you tell Claude, add:

- the iOS version (Settings → General → About)
- the IDs you skipped or could not set exactly
- whether you used VoiceOver

## Edit list

### Block A: sliders (60 images)

| IDs | Slider | Values |
| --- | --- | --- |
| A01–A04 | Belichtung (EXP) | −100, −50, +50, +100 |
| A05–A08 | Brillanz (BRL) | −100, −50, +50, +100 |
| A09–A12 | Glanzlichter (HIG) | −100, −50, +50, +100 |
| A13–A16 | Schatten (SHA) | −100, −50, +50, +100 |
| A17–A20 | Kontrast (CON) | −100, −50, +50, +100 |
| A21–A24 | Helligkeit (BRT) | −100, −50, +50, +100 |
| A25–A28 | Schwarzpunkt (BLK) | −100, −50, +50, +100 |
| A29–A32 | Sättigung (SAT) | −100, −50, +50, +100 |
| A33–A36 | Lebendigkeit (VIB) | −100, −50, +50, +100 |
| A37–A40 | Wärme (WRM) | −100, −50, +50, +100 |
| A41–A44 | Farbton (TNT) | −100, −50, +50, +100 |
| A45–A48 | Schärfe (SHP) | 25, 50, 75, 100 |
| A49–A52 | Auflösung (DEF) | 25, 50, 75, 100 |
| A53–A56 | Störungen reduzieren (NRD) | 25, 50, 75, 100 |
| A57–A60 | Vignette (VIG) | −100, −50, +50, +100 |

### Block B: two sliders, order of operations (8 images)

| ID | First | Second |
| --- | --- | --- |
| B01 | Belichtung +50 | Kontrast +50 |
| B02 | Kontrast +50 | Belichtung +50 |
| B03 | Belichtung +50 | Schwarzpunkt +50 |
| B04 | Helligkeit +50 | Kontrast +50 |
| B05 | Kontrast +50 | Sättigung +50 |
| B06 | Wärme +50 | Sättigung +50 |
| B07 | Sättigung +50 | Lebendigkeit +50 |
| B08 | Belichtung +50 | Wärme +50 |

B01 and B02 are the same pair in reverse order on purpose: if the results differ, the set order matters.

### Block C: colour space (3 images)

Same picture as block A, saved with the Display P3 colour profile. File names end in `_P3`.

| ID | File | Slider |
| --- | --- | --- |
| C01 | `C01_SAT+50_P3.jpg` | Sättigung +50 |
| C02 | `C02_EXP+50_P3.jpg` | Belichtung +50 |
| C03 | `C03_CON+50_P3.jpg` | Kontrast +50 |

### Block D: filters (9 images)

The image is a colour cube without a photo. Leave the strength as it is.

| ID | Filter |
| --- | --- |
| D01 | Strahlend (VIV) |
| D02 | Strahlend warm (VVW) |
| D03 | Strahlend kalt (VVC) |
| D04 | Dramatisch (DRA) |
| D05 | Dramatisch warm (DRW) |
| D06 | Dramatisch kalt (DRC) |
| D07 | S/W Mittel (MON) |
| D08 | Silbertöne (SIL) |
| D09 | S/W Dunkel (NOI) |

## Block E: own photos (optional)

Real photos check that the synthetic results carry over. Your photos stay on your devices and are never put in the repository.

1. Pick 2 own photos: one with skin, one with sky or backlight.
2. Duplicate each photo 5 times: ⋯ → **Duplicate** (Duplizieren).
3. Open a master image from the table below, tap ⋯ → **Copy Edits** (Änderungen kopieren).
4. Open a duplicate, tap ⋯ → **Paste Edits** (Änderungen einsetzen).
5. Repeat for each row and each photo, one duplicate per row.

| Edit | Copy from |
| --- | --- |
| Brillanz +50 | A07 |
| Glanzlichter −50 | A10 |
| Schatten +50 | A15 |
| Auflösung +50 | A50 |
| Lebendigkeit +50 | A35 |

## If something goes wrong

| If | Then |
| --- | --- |
| The zip does not unpack | Tap it again; if it fails, download it again. |
| A slider overshoots | Drag back slowly, or use VoiceOver. |
| You edited the wrong image | Open it → Edit → **Revert** → Revert to Original, then edit again. |
| A batch has no `.AAE` files after unpacking on the PC | Turn on All Photos Data in Options and export that batch again. |

## Plan in numbers

80 images and 80 edits (A 60, B 8 slider pairs, C 3, D 9); 90 edits with block E. About 62 min of editing, about 85 to 110 min with download, import and export. Both are guesses and were not timed.

## For Claude: how the set is built

- **Rebuild:** `python3 -I bench/measurements/testimages.py OUTDIR`. The PC keeps `manifest.json` in the folder `fructus-measurements` under Pictures (Bilder); the zip holds only the images in `bilder/` and this guide as `ANLEITUNG.md`. `base/` (unlabelled copies of the two layouts as PNG and JPEG) stays on the PC.
- **Unpack results:** `measurements-results.zip` goes to `export/` in that folder; `bench/measurements/analysis.py measure` matches results to originals by the ID code, not by file name, and `fit` writes the curves (see `measurements-results.md`). Own photos stay in `photos/` there, outside the repository.
- **One image per value.** The `master` image holds a 21-step wedge, a 64-step wedge, smooth ramps, a 24-patch colour chart, saturated patches, a HaldCLUT level 8, edge and halo targets, a dark and a bright region, noise patches and contrast steps. No second image per value is needed.
- **Global sliders** (Exposure, Contrast, Brightness, Black Point, Saturation, Vibrance, Warmth, Tint) read the HaldCLUT, wedge and chart. If the HaldCLUT grey diagonal and the wedge disagree, the slider reacts to image content.
- **Local sliders** (Brilliance, Highlights, Shadows, Definition, Sharpness, Noise Reduction) read the edge targets, regions and noise patches. Vignette reads the flat background.
- **Filters** run on a separate level 12 HaldCLUT (1728 × 1728 px) for a finer look-up table.
- **Not verified:** the iOS menu wording above (Save Images, All Photos Data, Compress); whether All Photos Data keeps `IMG_E*` plus `.AAE` in a batch export; whether the `.AAE` stores the exact slider values; duplicating several photos at once.

See also `docs/development/rendering.md`, the render chain the results are compared with.
