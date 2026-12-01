# Cold read: Export sheet and "Format and size"

As of 2026-11-30, images: `docs/development/views/export/implementation.png`, `docs/development/views/format/implementation.png`

Verdict from the images only. Touches are counted from "Done", without its own tap.

| Task | Way | Touches | Words to understand | Verdict |
|---|---|---|---|---|
| X1 Keep as a new file | "Save as copy" | 1 | Copy, Pictures/Fructus | OK |
| X2 Replace the original | "Replace original", then Android's prompt | 1 + system dialog | Original, replace, "Android asks once" | OK |
| X3 Send | "Share" | 1 (without knowing size and place) | Share; whether 4.2 MB and location go along is not stated | slows |
| X4 Screenshot to clipboard, screenshot gone | "Copy and delete screenshot" | 1 | Copy, trash | OK |
| X5 Make smaller | Row "Format and size", "Smaller", arrow back, save | 4 | Format, size, Optimal, Smaller | slows |
| X6 Remove the shooting location | Row "Format and size", switch "Remove location", back, save | 4 | Format and size (does not mention location), shooting location | slows |
| X7 Know place and size | Subtitles "in Pictures/Fructus" and "JPEG · Optimal · 4.2 MB" | 0 | MB, Pictures/Fructus | OK |

## Findings

### Blocks

- None. Every task can be solved with the visible words.

### Slows

- X5, page "Format and size": "Smaller" names no number, only "can cost fine detail"; how much smaller shows only after going back. Suggestion: show the estimated size at every step ("about 1.9 MB"), not only under the chosen one.
- X5: The preset "Optimal" makes the file larger than the original (4.2 instead of 3.8 MB); whoever wants small looks in the row "Format and size", which at first glance looks like a heading. Suggestion: give the row a surface and replace "size" with "quality and size"; rename "Optimal" (for example "Same quality").
- X6 and X3: "Remove location" hides behind "Format and size", and the sheet does not show the state of the switch; when sharing one does not know whether the location goes along, and it stays in by default. Suggestion: subtitle "JPEG · Optimal · 4.2 MB · with location" and the row "Remove location" as a switch of its own on the first sheet or at the start of the page; on by default for sharing.
- X2: Replacing the original cannot be undone, and the sheet does not say whether there is a trash; in the screenshot case it says "no prompt", in the photo case "Android asks once". Suggestion: name uniformly what happens and whether it can be restored ("Original goes to the trash").
- X4: "Copy" also means "Save as copy" (file) and "Copy to clipboard" in the same sheet. Suggestion: "Copy to clipboard, delete screenshot".
- The sheet has no visible heading; the first row "Format and size" looks like the title. Suggestion: title "Save and share" above the list.

### Looks wrong

- Photo, light: "Replace original" has almost the same fill as the main action and invites as a second recommendation. Suggestion: only "Save as copy" filled, "Replace original" as an outline.
- Text 200 %, `implementation.png` export (right): "Save as copy" wraps to three lines, the text sits tight at the edge of the pill. Suggestion: raise the line height of the surface and the inner padding on the right.
- Text 200 %, page "Format and size" (right): The sheet fills the screen, the description of "Remove location" is cut off at the bottom, with no hint of scrolling; the title reaches almost to the edge. Suggestion: keep the content scrollable with a visible cut-off, move the switch "Remove location" up.
- Dark: The edge of the sheet barely stands out from the dark background. Suggestion: tint the sheet one step lighter than the photo surround.
- Light and dark: The last entry sits just above the lower edge, with no visible gap to the gesture bar. Suggestion: account for the lower system inset.

## Done

All findings done at the request of the user (2026-11-30):
- Heading "Save and share" on the sheet.
- "Format and size" as a filled surface with an arrow; the row says "with location" or "without location" as soon as the image has a location.
- "Smaller" and "Optimal" show their size before one chooses; "Remove location" appears only if the image has a location.
- "Replace original" outlined instead of filled; afterwards the note offers "Undo".
- Uniform: "Without prompt from Android" and "With one prompt from Android".
- The subtitle of "Copy and delete screenshot" names clipboard and trash.
- At text 200 % a fade at the lower edge shows that more follows; more space at the bottom; lighter sheet surface for the edge in dark mode.
- Remains: "Optimal" may be larger than the original (lossless relative to the edited image, PLAN 6.7).

## Round 2 (acceptance test kgn-xqa, 2026-11-30)

Cold read of phone screenshots and renders of the sheet and the format page. Done:

1. Replace original says what it does: "Overwrites the photo after one prompt from Android" or "…, no prompt".
2. Share and Copy to clipboard have subtitles.
3. The chevron of "Format and size" has full contrast.
4. The disabled replace reason reads "Original no longer available. Use Save as copy." in readable contrast.
5. Each format option carries its own size in the same place; the original size stands once under the title.
6. The quality slider has end labels and shows the size next to its value.
7. Sizes keep number and unit together (no-break space).
8. The summary card says "Location kept" or "Location removed".
9. The format page drops its divider when no toggle follows.

Not done, against the chosen variants: hiding Done and close while the sheet is open (editor variant A, the scrim covers them), and moving "Copy and delete screenshot" from the primary place (export variant A, qhw-nf6). "Optimal" being larger than the original goes to the release step (performance and size).
