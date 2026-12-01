# Cold read: Start view

As of 2026-11-30, images: docs/development/views/start/implementation.png, app/build/screenshots/start-en-empty-360.png

| Task | Way | Touches | Words | Verdict |
|---|---|---|---|---|
| S1 Open a photo from the gallery | Large button "Choose photo" at the bottom | 1, then the system picker (not visible) | Choose, photo | OK |
| S2 Open an image file from storage | Text button "Open file" at the very bottom | 1, then the file picker (not visible) | Open, file | OK, button small |
| S3 Continue the last edit | Card "Continue draft" with preview image | 1 (guessed, the card does not look like a button) | Continue, draft | slows |

## Findings

### Blocks

- Nothing. For every task a way is visible.

### Slows

- S3: The card has no arrow, no button shape and no edge. I read it as a note, not as a button. The touch stays a guess.
- S3: "Draft" means "text draft" to me. That it is my last edit is told only by the preview image, the file name and the date.
- The text "No image open yet." stands centred above and reads like a contradiction to the card below ("there is something").
- S1 versus S2: Where the difference between "Choose photo" and "Open file" lies (gallery versus files) is stated nowhere. Whoever looks for a photo in storage hesitates.
- S2: "Open file" is plain text. Visible height about 20 dp, the touch target is not visible and may be under 48 dp.

### Looks wrong

- Card: the surface is almost as light as the background (light and dark, estimated below 1.5:1). As a control it lacks the 3:1 contrast.
- 200 %: The file name breaks in the middle of the name ("PXL_20261128_09" / "0712.jpg"), the date splits off "09:14". The preview image sits in the middle, the title at the top. Nothing is cut off, but the card fills about a quarter of the height.
- The second line of the card (grey, about 12 sp) and the button type at 100 % (about 13 sp) are small. The contrast looks sufficient, I did not measure.
- Nothing carries meaning through colour alone. The image icon in the circle is decoration.
- English image without draft: calm and clear, only two ways.

## Follow-up (2026-11-30)

- Draft card with a frame in the `outline` role, so that it is recognisable as a surface to tap; images rendered again.
- Remains: "Open file" as a text button has a 48 dp hit area (Material 3). The sentence "No image open yet." and the long file name stay as in the chosen variant.
