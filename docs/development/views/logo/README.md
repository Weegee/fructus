# Fructus logo proposals

Five monochrome proposals: a picture frame, an apple wedge (a slice as cut from an apple: curved
skin edge outside, two straight cut edges meeting at a notched core side, optional seeds and skin
band; no leaf, no stem, no apple outline) and a pencil beside it. All are drawn on the 108 dp
adaptive-icon canvas, one ink colour on transparent, centred and kept within a 30 dp radius, inside
the 33 dp radius of the 66 dp safe circle with margin. Nothing is wired into the app yet.

Overview: `variants.png` (512 px, 48 px, circle and squircle masks, light and dark, themed icon).
Sources in `draft/logo-a.svg` to `logo-e.svg`; `draft/render.sh` rebuilds all PNGs.

| | Idea |
|---|---|
| A | Thin square frame, solid wedge standing on its core with a skin band and seeds, outlined pencil leaning beside it. The quiet default. |
| B | Heavy rounded frame, outlined wedge lying tilted, solid pencil that cuts into the frame corner (knocked-out gap). |
| C | Landscape hairline frame, geometric wedge standing on its skin edge (core down) with seeds, upright solid pencil. |
| D | Frame plus inner mat, wedge as negative space in a solid photo, pencil standing tip up. |
| E | Viewfinder corner brackets instead of a closed frame, solid wedge lying on its side with bowed cut edges, pencil as one round stroke. |

Recommendation: D, because the solid photo with the wedge cut out stays readable at 48 px and in the
themed monochrome icon, where thin lines (A, C) and outlines (B) fade. A is the pick if the wedge
must read most clearly as a fruit slice.

Themed icon: Android uses only the alpha channel, so every variant uses true transparency for gaps
and cut-outs; the themed tiles in `variants.png` show that reading.

## B2: refined proposal from B

Owner pick: B (heavy rounded frame, solid pencil cutting the corner). B2 swaps the wedge for a minimal
apple. Source `draft/logo-b2.svg`, rebuilt by `draft/construction-b2.py` (all numbers below derive
from it), sheet `b2.png` (B, the clean B2 mark and B2 with construction guides, masks, themed, 48 px).

Apple: solid, not outlined. The frame and the pencil are heavy solid masses; a thin outline apple
would be the only light element and would vanish at 48 px. The apple is symmetric: two soft shoulders meeting in a shallow dimple, widest at 0.42 of the
height, tapering to a flatter base with a very gentle notch, a short straight stem; no inner lines,
no leaf, no bite, so it stays clear of the famous mark.

Proportions (canvas units of the 108 grid, phi = 1.618):

| Part | Value | Rule |
|---|---|---|
| Frame stroke s | 5.0 | module |
| Frame inner / outer | 30.0 / 40.0 | outer = inner + 2 s |
| Frame corner radius | 7.5 outer, 2.5 inner | stroke centre line radius s, so 1.5 s and 0.5 s |
| Apple body | 18.5 high, 17.4 wide | frame inner : body height = phi : 1; width 0.94 of height |
| Apple stem | 2.7 high, 1.9 wide | body / phi^4 high, s / phi^2 wide |
| Space around apple | about 5 to 6 | close to one stroke s |
| Pencil length | 30.0 | equals frame inner size |
| Pencil width | 7.1 | length / phi^3 |
| Pencil tip | 11.5 | width x phi, so body 18.5 equals the apple body |
| Pencil end radius | 2.5 | equals the inner frame radius |
| Cut gap around pencil | 3.1 | s / phi |

Angles: the pencil axis and the cut edges run at 45 degrees, perpendicular to the frame diagonal. The
frame corner (stroke centre line) lies where the pencil tip cone starts, so the cut sits at the golden
section of the pencil (0.382 from the tip).

Centring: the heavy frame sits top left and the pencil sticks out bottom right, so the bounding box
centre and the mass centre disagree (about 3.7 and 1.7 units). B2 is shifted so the mean of the ink
mass centre and the bounding box centre lies on the canvas centre (54.0, 54.0; mass centre 52.2, 53.1,
box centre 55.8, 54.9). The apple itself is placed by its own mass centre in the frame. The farthest
ink point is 29.7 from the centre, inside the safe radius of 33 with a margin of 3.3.

Reading: at 48 px the apple body is about 12 px and the stem about 2 px, still an apple in the circle
mask; the themed tiles keep the cut gap as real transparency. Not tried in a real launcher.

## B3: B2 composition with the new apple

Source `draft/logo-b3.svg`, rebuilt by `draft/construction-b3.py` (numbers below); final sheet
`b3-final.png` (512 px clean and as Play icon, circle, squircle and rounded square on light and dark
wallpaper, themed light and dark, size ladder 16 to 96 px, 48 px blur and grayscale), rendered by
`draft/render-b3.py`. Android drafts in `b3/`: `foreground.svg` (dark ink), `monochrome.svg`,
`background-pink.svg` and the Play icon `play-512.png`.

Change from B2: frame and pencil stay (heavy outline container, solid pencil cutting the corner at 45
degrees). The apple is solid with a slim stem leaning right, one leaf on the left attached to the
stem, a crescent highlight cut out at the upper left and a small notch at the base; no bite. It is
drawn from scratch and differs from the famous mark in leaf side, attached leaf, stem lean, highlight
and the container, following research P8 (differ in silhouette, construction and details). This
describes the drawing; it is not a legal assessment.

The real system is the keyline grid and the pixel legibility rules; the golden ratio is used only where
it does not fight them (research P5.5: weak evidence, no icon studies).

Numbers (canvas units of the 108 grid):

| Part | Value | Rule |
|---|---|---|
| Frame stroke s | 5.0 | at least 4.5 units (P4.1) |
| Frame inner / outer | 32.0 / 42.0 | largest size that keeps all ink inside 33 (P1.1) |
| Frame corner radius | 7.5 outer, 2.5 inner | one radius family (P7.1, P7.3) |
| Minimum gap and detail width | 3.1 (s / phi) | stem width, cut gap around the pencil, highlight, clearances |
| Apple body | 20.4 high, 20.0 wide | frame inner / phi would be 19.8; +3% as a round motif (P5.3) |
| Apple with stem and leaf | 25.8 high | clearance to the frame inner edge 3.1 = one gap |
| Stem | 3.1 wide, leaning about 15 degrees right | s / phi |
| Leaf | 10.2 long, 3.9 wide | body / 2, length / phi^2 |
| Highlight | crescent, 3.2 wide at most, rim to the apple edge about 3.5 | at least the minimum gap |
| Pencil | 32.0 long, 7.6 wide, tip 12.2, end radius 2.5 | length = frame inner, width length / phi^3 |

Keyline logic (P5.3): the container is the square keyline; the apple is the round motif and is drawn
slightly larger than a square of the same weight would be (the Material circle to square ratio is
176 : 152 = 1.16; here the overshoot is only 3% because the clearance rule limits it).

Optical centring (P5.1): the ink mass centre (52.0, 53.2) and the bounding box centre (55.9, 54.8) differ
because the pencil sticks out bottom right; the mean of the two (54.0, 54.0) sits on the canvas centre.
The farthest ink point is 31.6 from the centre, inside the 33 safe radius with 1.4 margin.

Accent (owner pick): Baker-Miller pink #FF91AF and the dark ink #1C1B1F, contrast 8.09 : 1; white ink would
give only 2.12 : 1 and fails the 3 : 1 rule (P4.5). Until 2026-12-16 the mark was dark ink on pink; since
then (owner pick) the release shows the pink mark on dark ink, and a build with `-Pfructus.appIdSuffix`
("Fructus Dev") keeps dark on pink (`app/src/dev/res`). `colours.png` shows both under round and square
masks on light and dark wallpaper, rendered by `draft/render-colours.py`. The cut gaps and the highlight
are real transparency, so the background shows through. The themed icon uses `monochrome.svg` (one ink,
alpha only; Android takes the colours from the wallpaper).

Checklist result (research, final checklist):

| Item | Result |
|---|---|
| Android: 108 dp layers, logo within 66 dp, monochrome layer, no baked shadows [P1] | pass |
| Play: 512 px full-square sRGB PNG, no transparency, no badges [P1.9] | pass (RGB PNG, no alpha) |
| PWA maskable: content inside the 40 percent circle (43 units) | pass (31.6) |
| KDE and GNOME: 2 to 3 major shapes [P4.4] | pass (frame, apple, pencil) |
| Strokes at least 4.5 units (2 px at 48 px) [P4.1] | partial: frame 5.0 and pencil 7.6 pass; stem, gaps, highlight 3.1 to 3.9 do not; they are 2 px at launcher size (72 units shown as 48 px) but 1.4 px if the whole 108 canvas were scaled to 48 px |
| Contrast at least 3 : 1 for half the icon [P4.5] | pass (8.09 : 1) |
| Circles larger than squares, optical centring [P5.1, P5.3] | pass |
| Blur and grayscale test [P4.6] | pass: frame, apple blob and pencil stay separate; the leaf and highlight blur out |
| 16 px recognisability [P4.6] | marginal: frame and pencil read, the apple is a blob |
| Pixel snapping of small sizes [P4.2] | not done (vector draft only) |
| Familiar, concrete, simple motif [P6] | frame, apple and pencil by construction; familiarity not tested with people |
| One grid, stroke, radius, palette for the family [P7.1] | pass for Fructus; other apps not built yet |
| Apple and KDE variants, silhouette versus famous marks [P8] | Apple and KDE not built; silhouette differs; no legal assessment |
