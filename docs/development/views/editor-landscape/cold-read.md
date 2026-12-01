# Cold read: Editor in landscape

As of 2026-11-30, image: docs/development/views/editor-landscape/implementation.png

| Task | Way | Touches | Words | Verdict |
|---|---|---|---|---|
| E1 Raise exposure by 10 | Exposure is already selected (+26); drag the slider to +36 or tap Plus at the end of the slider repeatedly | 1 drag (not exact to the value) or 10 taps if Plus makes 1 step each | Exposure, +26 | slows |
| E2 Undo the last change | Curved arrow top left | 1 | none (icon only) | OK |
| E3 See the original | Text "Compare" top right | 1 (tap or hold, not visible) | Compare | slows |
| E4 Discard all adjustments | Text "Reset" top right | 1 (confirmation unknown) | Reset | slows |
| E5 Set contrast to exactly −3 | No contrast visible; the row shows Auto, Exposure, Brilliance, Highlights, Shadows and looks complete | not derivable; if hidden: swipe, tap, 3 times minus = 5 or more | Auto, Exposure, Brilliance, Highlights, Shadows | blocks |
| E6 Leave the editor | Cross top left or Done top right | 1 | Done (the cross is an icon) | slows |
| E7 Reach the slider at text size 200 % | Slider and the "Exposure" row are missing in the image; three header lines, the tool row and the bottom bar fill the height | not reachable | Done, Compare, Reset, Auto, Exposure, Brilliance, Highl, Adjust, Filters, Crop | blocks |

## Findings

### Blocks
- E5: Contrast does not appear in the tool row, and nothing shows that it swipes; the five tools reach almost to the edge and look complete.
- E7: At 200 % the slider is not visible; the header lines and the bar at the bottom leave it no room, and nothing hints at scrolling.

### Slows
- E1: On the slider one unit is about 1.4 dp wide; no finger hits exactly +10. The step of Plus and Minus is not visible, and a number input is missing.
- E3: "Compare" does not say that the original appears; whether tapping toggles or holding is needed is stated nowhere.
- E4: "Reset" leaves open whether all tools or only the selected one, Exposure, are reset; it stands next to "Compare" and looks the same.
- E6: The cross and "Done" do not say what happens to my changes (save, discard, export); "Discard" or "Save" is missing as a word.
- "Auto" looks like a tool with a slider but is probably an action; whoever taps it does not know what changes and whether it can be undone.
- Undo, Compare and Reset are small texts and icons in the top row, far from the thumb at the bottom; the bottom bar holds only area switches.
- At 200 % the values under the tools (+26, +12) are cut off at the lower edge; I can no longer read the state.
- At 200 % only three tools are half visible ("Highl" cut off); that the row swipes can only be guessed.

### Looks wrong
- At 200 % "Reset" stands alone in a second line on the left, "Compare" to the right of it; the arrangement jumps compared with 100 %.
- At 200 % "Adjust" and "Crop" touch the edges of the bar; "Crop" looks clipped at the right edge.
- The captions under the tools (Exposure, +26) are very small at 100 %, about 11 sp.
- Right edges diverge: Done, Reset, value +26 and Plus end at four different places.
- The slider handle is a thin line; it looks hard to grab, and the zero mark is barely visible.
- A grey strip lies above the photo at the top; at 200 % the photo has margins at the top and bottom, at 100 % it does not.

## Done

- E7: Slider and bottom bar stay fixed in landscape; with large text only the part above scrolls (implementation.png new, 2026-11-30).
- The other findings also apply in portrait and are already in the cold-read report of the editor; they stay open for the acceptance test of the editor.
