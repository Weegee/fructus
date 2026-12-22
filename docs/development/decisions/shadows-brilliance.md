# Shadows + and Brilliance decision (M3)

Status 2026-12-01: **decided after the visual check; in the render chain (step 6)**. Shadows + and Brilliance
both use the measured model on the edge-aware guide (`mod`), with a colour-safe luminance ratio. The local
Laplacian (`llf`) and the tone equalizer (`te`) stay out.

## Visual check (2026-12-01, blind, owner)

- Shadows +100: `mod` best, the phone worst (colours distorted).
- Brilliance +100: `mod` best; `llf` too bright on yellow; the phone worst (artefacts).
- Brilliance -100: `llf` best; `mod` and `te` lost the colour of some colours completely (12 to 22 % of the
  pixels newly clipped).
- Cause in `mod`: the gain was applied per RGB channel and clipped, so saturated colours ran to white or grey.
- Fix: the gain is a ratio of the luminance, limited so that no channel passes 1; chromaticity and hue stay
  and only the luminance is limited. A soft floor (0.02 of the range) keeps dark colours off exact black.
  Round two of the blind check on Brilliance -100 (render chain, old candidate, phone result, new labels):
  the owner picked the render chain with the colour fix as best and the phone result as worst (artefacts);
  the old candidate lost colours. Brilliance - stays with `mod`.

## After the fix

| Test image value | Colour lost % | Clipped % | Hue error max | Halo over/under, width | Codes / step | Distance to phone |
| --- | --- | --- | --- | --- | --- | --- |
| Shadows +100 before / after | 0.0 / 0.0 | 2.9 / 2.9 | 12.2 / 0.5 deg | 0.2 / 0.1 %, 0 px (same) | 215 / 217, 2 | 10.7 / 9.3 |
| Brilliance +100 before / after | 0.0 / 0.0 | 3.5 / 3.5 | 11.2 / 0.2 deg | 1.7 / 0.2 %, 12 px (same) | 198 / 197, 2 | 12.9 / 11.2 |
| Brilliance -100 before / after | 10.3 / 0.2 | 22.3 / 13.8 | 2.6 / 0.4 deg | 0.0 / 0.0 %, 0 px (same) | 188 / 186, 2 | 14.8 / 13.9 |

The phone itself: colour lost 0.1 to 0.2 %, clipped 0.7 to 1.4 %, hue error 8.7 to 13.3 deg. The remaining 13.8 %
clipped at Brilliance -100 are flat black areas of the test image that the phone keeps, not lost colours. The
strengths of `mod` are fixed at the values judged in the check (Shadows 0.22 and 0.80 at +50 and +100;
Brilliance 0.49 and 0.97 at +50 and +100, 1.26 and 2.76 at -50 and -100), not recalibrated: the colour-safe ratio
makes the mean change of the calibration patches unreliable.

## Result

| Slider | Pick | Why |
| --- | --- | --- |
| Shadows + | `mod` | owner's pick in the blind check; no halo (0.2 % over, 0 px), 3 ms for 12 MP |
| Brilliance +/- | `mod` | owner's pick at +100, and at -100 after the colour fix (round two) |
| both | not `llf`, not `te` | `llf`: halo of 70 px at Shadows +100 (3.7 %), ten times the GPU time; `te` lost colour |

## Measured

At ±100, equal mean luminance change as the phone (details and all values: [local-measurement.md](local-measurement.md)):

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
  codes; the largest step is 2 to 3. The count is without the app's dither. The automated test
  (`bench/tests/test_art.py`) keeps a floor per slider (205, 185 and 180 codes) and a step of at most 4.
- **Preview and export** differ by 0.3 to 0.55 codes mean for `te` and `mod`; the guide at a fixed analysis
  size works. `llf` differs by about 1 code.
- **Brilliance -:** `te` crushes the dark mid tones (12 to 15 % of the pixels newly at 0 or 255), `mod` 22 % at
  -100 because its table is scaled to 2.8 times the measured -50.
- **Licences:** all code is new, GPL-3.0-or-later; ideas from darktable and papers (see evidence). The local
  Laplacian filter is not in the app, only in the bench (patent search: [local-measurement.md](local-measurement.md)).

## Open

- Banding at ±100: try the app's dither, or a smoother tone curve; neither is measured.
- Brilliance halo at +50 and +100 (`mod` 42 px at +50): tune the guide edge threshold on photos.
- Brilliance -100: the strength range of `mod` and `te` is too large; the phone's -100 is not a scaled -50.

## Questions for M3b

1. Does the phone's guide (bilateral grid or pyramid) show a halo of 70 px at Brilliance -100 because of its
   guide, or because of the curve?
2. Which analysis size does the phone use for the guide?
3. Is the colour of Shadows + a luminance ratio, as here, or per channel? Our hue change is 12 to 13 degrees,
   the phone's 9.
