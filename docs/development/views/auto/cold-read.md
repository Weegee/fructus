# Cold-read report: Auto button (built)

Read by a fresh agent without prior knowledge, from the rendered images only (`app/build/screenshots/auto-*.png`, the built ones copied here as `built-*.png`, and the editor before the tap). Note: the "before" image comes from another test state (sliders already set), so Auto there starts from other values than in the "after" images.

## Tasks walked through

Task 1, improve the photo with one tap (editor-before, auto-light-448):
1. Find the round wand button at the left end of the chip row, labelled "Auto". Tap it. Total: 1 tap.
2. A bar appears above the panel: "Auto hat 6 Regler gesetzt." with "Rückgängig". The chip values change (Belichtung +26 to +18, Brillanz +12 to +9, Glanzlichter -30 to -22, Schatten +18 to +14).
- Words to understand: Auto, Regler, gesetzt. The photo looks the same before and after.

Task 2, fine-tune one slider afterwards:
1. Belichtung is already selected, its slider sits at the bottom. Drag the thumb (1 gesture). Total: 1 drag.
2. For another slider: tap its chip (Brillanz, Glanzlichter, Schatten; Kontrast needs a swipe), then drag. Total: 2 steps, 3 with a swipe.
- Words: Belichtung, Brillanz, Glanzlichter, Schatten, Kontrast, the numbers, "-" and "+" buttons.

Task 3, take the automatic change back:
1. Fast path: tap "Rückgängig" in the bar. Total: 1 tap, only while the bar is visible (its duration is not shown).
2. Later path: tap the left arrow icon above the chips (icon only, no word). Total: 1 tap.
3. Not this: "Zurücksetzen" sits next to "Vergleichen" and would likely wipe all edits, not only Auto.
- Words: Rückgängig, Zurücksetzen, Vergleichen, the arrow icons.

## Blockiert (blocks a task)

- auto-landscape-font200-800.png: the whole chip row is gone, with the Auto button and all slider chips; only Belichtung and its slider remain; add the chip row as a horizontally scrolling strip (or a scrolling panel) that stays reachable at 200 % in landscape.

## Bremst (slows a task)

- auto-font200-360.png, auto-landscape-font200-800.png: "Zurücksetzen" wraps onto its own row and pushes the chips down; keep undo, redo, Vergleichen and Zurücksetzen in one row, with Zurücksetzen as an overflow item at large text.
- auto-light-448.png: three ways to go back look alike (Rückgängig in the bar, arrow icon, Zurücksetzen); risk of tapping Zurücksetzen and losing manual edits; keep the bar action, add a confirm or a distance for Zurücksetzen.
- auto-light-448.png: Rückgängig is in a bar that vanishes on its own; after that only the unlabelled arrow remains; give the arrow a content description and keep the bar long enough to read and tap.
- auto-font200-360.png, auto-landscape-font200-800.png: the bar grows to three lines and covers the photo, so the result cannot be judged while undo is offered; shorten the text ("Auto: 6 Regler") or place it above the bottom nav and not over the picture.
- auto-light-360.png: only 4 of the 6 changed values are visible, "6 Regler" is not shown anywhere else; name the changed sliders or mark them on the chips.

## Sieht falsch aus (looks wrong)

- editor-before.png vs auto-light-448.png: the photo is visually identical and Auto lowers values that were already set (+26 to +18); the person cannot see an "improvement"; check the demo data or show that Auto starts from zero, and point to Vergleichen.
- auto-font200-360.png: bottom labels "Anpassen" and "Zuschneiden" touch or cut at the screen edges and the latter has a smaller font than "Filter"; allow wrapping or ellipsis with equal sizes.
- auto-light-448.png: the Auto chip keeps the same pale look after use, with no applied state; acceptable as an action, but a short "Auto" highlight until the next edit would confirm it.
- auto-en-dark-360.png: "Shadow" and its value are cut at the right edge; this reads as scroll, but a fade or a visible half chip is clearer.

## Umgesetzt (done)

- Blockiert, landscape at 200 %: the tool row is not gone, the upper part of the panel scrolls (as since vky-m86). A new render scrolls the panel and asserts that Auto is displayed (`ScreenshotTest.autoLandscapeFont200Scrolled`, image `built-landscape-font200-800-scrolled.png`).
- Bremst, "Zurücksetzen" wraps at 200 %: the action row is older than Auto and unchanged here; it stays as it is, outside this view.
- Bremst, three ways back: Reset is one undo step too, so no loss; Undo in the message and the undo arrow both take Auto back in one step. No confirmation added (Undo over a question).
- Bremst, the message vanishes: it stays until closed when TalkBack is on; otherwise the undo arrow (spoken "Undo") takes Auto back at any time, so the short message is kept as planned.
- Bremst, message over the photo at 200 %: done in the build: messages moved from above the navigation to the foot of the photo, as variant B shows, so they never cover the slider; at 200 % the photo stays visible above the message, and the message closes after a few seconds.
- Bremst, not all changed sliders visible: every changed slider carries a ring and its value, and the row scrolls; that is the existing pattern for changed sliders.
- Sieht falsch aus, photo unchanged: a test artefact (both states use a synthetic image, the before state other values); the real effect is checked on the phone in Plan 010.
- Sieht falsch aus, cut navigation labels and cut last chip at 200 %: older than Auto, unchanged; the cut chip is the scroll hint of the row.
- Sieht falsch aus, no applied state on Auto: kept on purpose; Auto is an action, the rings on the sliders show what it set.

