# Cold-read report: Filter area (built)

Read by a fresh agent without prior knowledge, from the images only.

Image abbreviations: light = built-light-448, dark = built-dark-448, font = built-font200-360, landscape = built-landscape-font200-800.

## Tasks walked through

**1. Look at looks and choose one.** On light/dark: tap a preview in the strip (1 tap per look, the large photo shows it at once), 4 are visible, more by swiping (how many is not visible). The chosen one is recognisable by frame, check mark and bold type. Then "Done" top right (1 tap, far from the thumb). On landscape: no strip, task cannot be done.
Words: Filter, Analog, Matte, Airy, Rosy, Done.

**2. Make the look weaker or stronger.** On light/dark: drag the slider "Strength" with value 70 % (1 drag) or tap "−"/"+" (step size unknown). The value stands to the right, the slider sits at the bottom in the thumb area. Good.
Words: Strength, %.

**3. Back to no filter, or undo.** Three possible ways, none is labelled "no filter": arrow top left in the area (undo, 1 tap per step), "Reset" (1 tap), slider to 0. A tile "None"/"Original" is not visible in the strip.
Words: Reset, Compare, Done, X (close), arrows for Undo/Redo (icons only).

## Findings

**Blocks a task**
- landscape: The look strip is missing entirely, with no hint of swiping or scrolling; choosing a look is impossible; make the strip reachable in landscape at 200 % too (scrollable area, strip first).
- landscape: Which look is active is stated nowhere (Strength without a name); show the name of the look next to "Strength".

**Slows a task**
- all: Unclear how to get to "no filter"; tile "None" first in the strip, row "Reset" only if it is clear what it resets (only the filter or the whole photo).
- all: "Reset" and "Compare" are unclear (tap or hold? What is compared, what is reset?); "View original (hold)" and "Remove filter" would be clearer.
- light/dark: Only 4 looks visible, the 5th tile is cut off, its name legible only as "("; the cut-off is fine as a swipe hint, but the number of looks is unknown.
- light/dark: Undo sits far left, hard to reach one-handed for right-handers; "Done" top right is also far away.
- light/dark: The previews show more image content (crane, person) than the large photo; it is unclear whether it is the same photo and whether they show 100 % or 70 %.
- font/landscape: "Reset" slips into a line of its own, the bar becomes uneven and costs space.

**Looks wrong**
- font, landscape: Bottom bar: "Crop" touches the right edge and is set smaller than "Adjust" and "Filters"; "Adjust" sticks to the left edge; no margin, type inconsistent; same size, wrap or abbreviation.
- light/dark: The slider handle is a thin line (roughly 4 dp wide), hard to hit; the track on the right is very pale (light) or almost black (dark), low contrast; the small dot at the end of the track looks like a stain.
- dark: The "Redo" arrow is (intentionally, disabled) very faint; state legible, but barely.
- light/dark: The photo takes only a third of the height, large empty bands above and below.
- font: "Done" almost touches the top edge.
- all: "−" and "+" on the slider are small (icons about 20 dp), touch target not visible.

## Handling of the findings

- Landscape at 200 % text, the looks row lies below the fold of the scrolling part. The same holds for the tool row in the Adjust area (same column); it stays so until the user reports it as an obstacle in daily use.
- "None" is the first tile of the row (circle with a slash); the row opens at the chosen tile, so "None" lies left outside the image. "Reset" in the Filter area removes only the filter.
- The tile at the right edge is cut off on purpose: it shows that the row continues.
- The thumbnails show the whole image cropped to the aspect ratio 4:3 on the tile; the preview above shows a different sample image because the test uses an image of its own.
