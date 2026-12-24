# Auto style: design variants

**Superseded on 2026-12-24:** Auto has one look since 0.6.0 and Bright is a filter, at the owner's wish. The menu and the line under Auto are gone; the settings page stayed with other content ([settings.md](../../decisions/settings.md)).

Status: **variant B picked by the user on 2026-12-22, built, accepted on 2026-12-23.** The built view is in `built-*.png`, the cold read in `cold-read.md`. Mock-up: `../draft/auto-style.html` (states `#a-rest`, `#a-menu`, `#b-settings`, `#c-sheet` and so on). App texts are German; the style names are the same in every language.

## Brief

1. Who: anyone editing a photo on the phone, one-handed; Auto is tapped once or twice per photo, the style is changed rarely.
2. Tasks: (1) apply Auto with the chosen style in one tap, (2) change the style, findable without instructions.
3. Styles: "Rich" (default; full, warm colours, natural brightness) and "Bright" (light, close to iOS). The choice is kept for every photo.
4. State: the Auto button names the current style; long press on it opens the chooser, and each variant adds a visible way there.
5. Not here: no strength slider, no third style, no other settings.

## Variants

Rendered dark at 448 dp, plus one or two states at 360 dp with 200 % text. The photo and the two looks are stand-ins, not the real Auto result.

- **A, arrow next to Auto** (`variant-a.png`). Bets on the way sitting where the action is: arrow or long press opens a menu, a choice applies at once. Costs 40 dp of the tool row.
- **B, settings page** (`variant-b.png`). Bets on an untouched tool row: long press opens the menu; the visible way is a gear in the top bar. The style is far from the button.
- **C, arrow and low sheet with previews** (`variant-c.png`). Bets on seeing the difference before choosing; a tap on a preview applies it. Costs 40 dp of the tool row, covers the photo and needs two extra renders.

Changed against the plain idea:

- All three name the style under "Auto", so the state is visible without opening anything.
- B shows both styles on the settings page instead of one "Auto-Stil" row with a dialog: one tap less. The gear sits in the editor itself, because photos are often opened from the gallery.

## Pick

**B**, picked on 2026-12-22: a gear in the top bar and a settings page, plus the long press on Auto. No reason was given.

## Built

- Walk on the built view: task 1 is one tap (word: Auto); task 2 is long press, tap (2 steps) or gear, tap, back (3 steps; words: Einstellungen, Auto-Stil, Bright, Rich). The style in use stands under "Auto".
- Acceptance on a Pixel 8 Pro, 2026-12-23: at the user's request the session walked it instead of them. Auto, the menu,
  the settings page with Back, the choice after a restart, Athletic at 100, 51 and 0 %, Undo and Save as copy work and
  look as picked. The accessibility tree holds only the settings page while it is open; TalkBack itself was not run.
