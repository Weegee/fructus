# Cold read: Crop

As of 2026-11-30, image: docs/development/views/crop/implementation.png

| Task | Way | Touches | Words | Verdict |
|---|---|---|---|---|
| C1 Straighten the photo (e.g. −3.5°) | Drag the ruler under the image, the number above shows the angle | 1 drag | Straighten, −3.5° | OK |
| C2 Crop to 4:3 | Shape button on the right ("4:3 landscape"), in the sheet the row "4:3" | 2 | Aspect ratio, 4:3 | OK |
| C3 Adjust the crop area | Drag an edge or corner of the frame | 1 drag | (no word) | OK |
| C4 Move the image under the frame | Drag inside the frame | 1 drag | (no word, not visible) | slows |
| C5 Rotate by 90° or mirror | "Rotate" or "Mirror" on the left | 1 each | Rotate, Mirror | OK |
| C6 Discard the crop | "Reset crop" | 1 | Reset crop | OK |
| C7 Save | "Done" top right | 1, then the export sheet | Done | slows |

## Findings

### Blocks

- Nothing. Every task has a visible way.

### Slows

- C7: Whether "Done" saves the crop or only closes the window is not visible; it opens the export sheet. Remains: chosen version of the editor, decided there.
- C3: With a locked shape (4:3), dragging an edge changes the whole frame, and nothing says that the shape is locked. Fixed: while dragging a handle, "Aspect ratio locked: 4:3" appears at the top of the image (with a free shape "Aspect ratio free"); the hint fades out after release.
- C5: The icons for Rotate and Mirror had no label. Fixed: a short text under the icon, the touch target stays 48 dp.
- C1: The ruler showed neither direction nor zero point. Fixed: numbers every 15° (−45 to 45) under the long ticks, they move along; the "0" belongs to the horizontal point.
- C6: Unclear whether "Reset" means only the crop or all changes. Fixed: in the Crop area the button is called "Reset crop", the other areas keep "Reset".
- "Compare" is unclear (hold or tap). Remains: chosen version of the editor, the acceptance test on the device settles it.
- C4: That the image can be moved within the frame is not visible. Remains: platform habit as in Google Photos and iOS, a hint would be noise for everybody who knows it.

### Looks wrong

- At text size 200 % the area is overfilled, "Reset crop" wraps and the name under "Crop" sits at the edge. Remains: as in the Adjust area, decided there; the photo keeps about a third of the height, the shape button moves into a line of its own.
- In landscape the controls are tight, "Done" is large at 200 %. Remains: chosen version of landscape; at 400 dp panel width "Reset crop" wraps into a second line, at 800 × 360 dp and 200 % the panel scrolls.
- Sheet "Aspect ratio", text 200 %: The text of the buttons Portrait/Landscape was smaller than the rest. Fixed: short words "Portrait" and "Landscape", up to two lines, text size follows the system.
- A dark rectangle in the photo looks like an error. Remains: belongs to the synthetic sample image.
