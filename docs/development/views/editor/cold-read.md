# Cold read: Editor

As of 2026-11-30, images: docs/development/views/editor/implementation.png, app/build/screenshots/editor-en-dark-360.png

| Task | Way | Touches | Words | Verdict |
|---|---|---|---|---|
| E1 Raise exposure by exactly 10 | Icon "Exposure" (shows +26, already selected), then "+" on the slider | 0 to 1, then 10 or more (step size unknown) | Exposure, +26, Plus | slows |
| E2 Undo the last change | Arrow pointing left, left of the icons | 1 | (no word, icon only) | OK |
| E3 See the original | Text button "Compare" | 1 or hold (not visible) | Compare | slows |
| E4 Discard all adjustments | Text button "Reset" | 1 (confirmation unknown) | Reset | slows |
| E5 Set contrast to exactly −3 | Swipe the icon row left, pick "Contras(t)", then "−" | 1 swipe, 1 pick, 3 or more | Contras(t), −3 | slows |
| E6 Leave the editor | "X" top left or "Done" top right | 1 | Done, X | slows |

## Findings

### Blocks

- Nothing. Every task has a visible way, but E1 and E5 can only be solved by counting with "+" and "−".

### Slows

- E1 and E5: The value +26 is display only, I see no way to type one. Exactly 10 or −3 works only through "+" and "−", and the step per touch is not visible. Dragging the slider is not exact.
- E1: Four brightness terms side by side (Exposure, Brilliance, Highlights, Shadows). I guessed "Exposure"; "Brilliance" stays unclear.
- E5: The icon "Contras" is cut off, at 200 % only three icons are visible, and in the English version "Contrast" is missing entirely ("Shadows" is clipped). That the row swipes can only be guessed from the clipped edge.
- E3: Whether "Compare" is held or tapped, and whether the comparison happens next to or instead of the image, is not visible.
- E4: "Reset" sits next to "Compare" (distance about 33 dp). Whether it means everything or only exposure, and whether it asks first, is not visible. With the undo icon alone it is uncertain whether the action can be reversed.
- E6: "X" and "Done" are both at the top, far from the thumb. Whether "X" discards and what "Done" does (save, share) is not visible.
- Touch targets under 48 dp (visible size, target unknown): "Done" about 40 dp high, undo and redo about 20 dp, "Compare" and "Reset" about 14 dp of text, "−" and "+" on the slider about 16 dp, slider handle about 4 dp wide.

### Looks wrong

- 200 %: The icon row shows only "Auto", "Exposure", "Brilliance" and half of "Hi". "Adjust" and "Crop" run to the edges, "Adjust" sits under the marker instead of inside it. The slider sticks to the bottom menu. The photo keeps only about a third of the height. The image is clipped on the right.
- Slider track: in light almost invisible (pale on white), in dark dark grey on black, estimated below 2:1, so below 3:1 for controls.
- Redo is recognisable as disabled only by grey, with no second cue.
- Text under the icons and the values are small (about 11 sp), the text buttons look like captions, not like buttons.
- The selected icon carries fill and bold type, so not colour alone. "Auto" has no ring and is the only one filled grey, so it looks different from the rest.

## Follow-up (2026-11-30)

- Slider track now in the `outline` role (3:1 against the surface); images rendered again.
- Remains: Material 3 enlarges the hit area of every button to 48 dp, even if the image looks smaller. Exact values go through − and + in steps of one (the number stands beside them). Whether "Compare" has to be held is settled by the acceptance test on the device.
