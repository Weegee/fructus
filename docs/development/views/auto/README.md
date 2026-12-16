# Auto button: design variants

Status: **variant B picked by the user on 2026-12-16 (claude-post fkernd), built.** The built view is in `built-*.png`, the cold read in `cold-read.md`. Mock-up: `../draft/auto.html` (states `#a`, `#b`, `#c`, `#a-improve` and so on).

## Brief

1. Who: anyone editing a photo on the phone, one-handed; Auto is tapped once or twice per photo.
2. Tasks: (1) improve the photo with one tap, (2) then fine-tune one slider, (3) take Auto back.
3. State: Auto sets up to seven sliders (Exposure, Brilliance, Brightness, Black point, Saturation, Vibrance, Tint); the sliders it set get a ring like any changed slider.
4. Feedback: a message "Auto set 6 sliders." with Undo; "Auto: nothing to change." when a tap changes nothing.
5. Not here: no strength slider, no compare view of its own (the editor has "Compare"), no "Improve" yet.

## Variants

Rendered 360 dp, light, right after a tap on Auto: `variant-a.png`, `variant-b.png`, `variant-c.png`; B also dark (`dark-b.png`) and at 200 % text (`font200-b.png`). `improve-*.png` show the same place later with a second button "Improve" (not built).

- **A, button in the action row.** Bets on the place of the other actions (undo, redo): Auto is an action, not a slider. Costs space: the row wraps at 360 dp.
- **B, first entry of the tool row.** Bets on the place people already look at when they adjust: Auto sits before Exposure, filled instead of ringed, without a value, never selected.
- **C, a row of its own above the tools.** Bets on a big, plain target; costs photo height.

Pick: **B** (as expected).

## Built

- Auto is the first item of the tool row, a filled circle with a wand, label "Auto", 12 dp to Exposure; TalkBack reads "Auto, Set light and colour automatically, button".
- Messages of the editor sit at the foot of the photo, as the variant shows, so the message after Auto never covers the slider.
- Walk on the built view (`built-*.png`): task 1 is one tap (word: Auto); task 2 is one drag on the selected slider or one tap on a slider name plus one drag (words: the slider name, its value); task 3 is one tap on "Undo" in the message or on the undo arrow (word: Undo).
