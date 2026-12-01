# Shadows + and Brilliance decision (M3)

Status 2026-12-01: **draft, visual check: pending**. Shadows +: tone equalizer (`te`), with the measured
model (`mod`) as the alternative. Brilliance: the measured model on the edge-aware guide (`mod`). The local
Laplacian (`llf`) stays out for Shadows. No candidate passes T-ART-1 and T-ART-2 at every value yet.

## Result

| Slider | Pick | Why |
| --- | --- | --- |
| Shadows + | `te`, alternative `mod` | no halo (0.2 % over, 0 px), closest to the phone result at +50 and +100, 3 ms for 12 MP |
| Brilliance +/- | `mod` | closest to the phone at three of four values, 3 ms; passes both tests at -50 only |
| both | not `llf` | halo of 70 px at Shadows +100 (3.7 %) and Brilliance ±100, ten times the GPU time |

## Measured

At ±100, equal mean luminance change as the phone (details and all values: [lokal-messung.md](lokal-messung.md)):

| Slider | Candidate | Halo over/under, width | Codes / largest step | Distance to phone, mean | GPU ms (12 MP) |
| --- | --- | --- | --- | --- | --- |
| Shadows +100 | phone | 0.3 / 0.9 %, 0 px | 240 / 4 | | |
| | `te` | 0.2 / 0.1 %, 0 px | 209 / 3 | 9.8 | 3 |
| | `mod` | 0.2 / 0.1 %, 0 px | 215 / 2 | 10.7 | 3 |
| | `llf` | 3.7 / 0.3 %, 70 px | 228 / 2 | 12.9 | 31 |
| Brilliance +100 | phone | -1.1 / 0.4 %, 0 px | 230 / 4 | | |
| | `te` | 4.6 / 0.1 %, 70 px | 169 / 3 | 12.6 | 3 |
| | `mod` | 1.7 / 0.2 %, 12 px | 198 / 2 | 12.9 | 3 |
| | `llf` | 1.5 / 0.1 %, 70 px | 241 / 2 | 18.9 | 32 |
| Brilliance -100 | phone | 2.1 / 0.0 %, 70 px | 253 / 2 | | |
| | `te` | -2.7 / 0.1 %, 0 px | 172 / 3 | 22.2 | 3 |
| | `mod` | 0.0 / 0.0 %, 0 px | 188 / 2 | 14.8 | 3 |
| | `llf` | 3.1 / 0.7 %, 7 px | 250 / 2 | 15.0 | 20 |

- **Banding:** `te` and `mod` fail T-ART-1 at ±100 (fewer than 224 codes) because the lift stretches the dark
  codes; the largest step is 2 to 3. The count is without the app's dither.
- **Preview and export** differ by 0.3 to 0.55 codes mean for `te` and `mod`; the guide at a fixed analysis
  size works. `llf` differs by about 1 code.
- **Brilliance -:** `te` crushes the dark mid tones (12 to 15 % of the pixels newly at 0 or 255), `mod` 22 % at
  -100 because its table is scaled to 2.8 times the measured -50.
- **Licences:** all code is new, GPL-3.0-or-later; ideas from darktable and papers (see evidence). UNVERIFIED:
  patents on the local Laplacian filter.

## Open

- Visual check of the five blind sheets by the owner: pending.
- Banding at ±100: try the app's dither, or a smoother tone curve; neither is measured.
- Brilliance halo at +50 and +100 (`mod` 42 px at +50): tune the guide edge threshold on photos.
- Brilliance -100: the strength range of `mod` and `te` is too large; the phone's -100 is not a scaled -50.

## Questions for M3b

1. Does the phone's guide (bilateral grid or pyramid) show a halo of 70 px at Brilliance -100 because of its
   guide, or because of the curve?
2. Which analysis size does the phone use for the guide?
3. Is the colour of Shadows + a luminance ratio, as here, or per channel? Our hue change is 12 to 13 degrees,
   the phone's 9.
