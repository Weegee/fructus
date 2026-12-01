# Filter area: design variants

Status: **variant A picked by the user on 2026-12-01 (claude-post wh7-j3d), built.** The built view is in `gebaut-*.png`, the cold read in `kaltlesen.md`. Mock-ups: `../entwurf/filter-a.html`, `filter-b.html`, `filter-c.html` (styles `filter.css`, `filter.js`).

## Brief

1. Who: anyone editing one photo on the phone, one-handed; the Filter tab is opened once or twice per photo.
2. Tasks: (1) look at my photo in a few looks and pick one, (2) make it weaker or stronger, (3) go back to none and undo.
3. State: 14 filters plus "Original" (none), one chosen at most; strength 0..100, default 100.
4. Slider: double tap resets to 100; "Original" removes the filter. Undo and redo stay in the action row.
5. Not here: no favourites, no filter editing, no compare view of its own (the editor already has "Vergleichen").

## Variants

Rendered 360 x 800 dp, light: `variante-a.png`, `variante-b.png`, `variante-c.png`; the favourite also dark (`variante-dunkel.png`) and at 200 % text (`variante-schrift.png`). All thumbnails are rendered by the real shader on a synthetic harbour image (`thumbs/`), no photo.

- **A, one row and a fixed slider.** Bets on consistency: the panel has the height of the Anpassen panel, so the photo never jumps when switching tabs; the slider is always at the same spot, disabled at "Original". About 3.5 tiles visible.
- **B, two rows and a slider line above.** Bets on overview: about 7.5 of 15 looks visible at once, so comparing looks needs less scrolling; the slider is one compact line, the tiles sit lowest at the thumb.
- **C, vertical list with the slider in the chosen row.** Bets on reading and large text: one name per row, TalkBack and 200 % text behave like a normal list; "Original" is pinned on top. Costs photo height (38 %) and shows only about 3 looks.

Pick: **A** (as expected). It matches the chosen editor variant (row of items, one slider below), keeps the photo size, and needs no new pattern; B is the likely second choice if you want to see more looks at once.

## Facts for the choice

- Chosen filter: 3 dp ring, check badge and bold name, so not colour alone. C uses a tinted row, a check mark and bold.
- "Original" is a tile with a slashed circle, not a thumbnail, so it cannot be mistaken for a look; it is always the first tile.
- Names are English adjectives in every language; only "Original" and "Stärke" are translated.
- Thumbnails show 100 % strength, not the current one (open: current strength would make them move while sliding).
- TalkBack order: close, done, photo, undo, redo, compare, reset, filter group (each tile "Matte, Filter 7 of 15, selected"), strength slider with plus and minus, navigation. In B the slider comes before the tiles.
- Reach: A has tiles mid-panel and the slider lowest; B has tiles lowest and the slider above them; C has everything in the lower half.
- Landscape: the photo takes the left two thirds and the panel moves to the right as a scrolling column; C is closest to that, A and B turn into a two-column tile grid with the slider pinned under it.
- Render check (`rendern-mobil`): A and B pass; C reports overlaps because rows scrolled out of its list count as targets (nested scroll area), which looks like a false alarm of the check, not seen in the images.
