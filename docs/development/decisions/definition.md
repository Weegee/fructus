# Definition decision (M3)

Status 2026-12-01: **decided after the visual check; in the render chain (step 11)**. The detail layer of the
edge-aware guide (`det`), with the colour-safe ratio and a soft cap on the detail gain (0.12 of the range).

## Visual check (2026-12-01, blind, owner)

Definition +100: the phone best; `det` worst because of colour loss, `llf` also with colour loss. The cause
was the same as for Brilliance: a gain per RGB channel, clipped. The fix is the luminance ratio and, for the
detail gain, a cap that limits the boost of single pixels softly (`u_detailCap`). Because that cap takes part
of the detail, the strength rose from 1.25 to 1.74 at +100 for the same mean change. Before / after at +100:
colour lost 9.7 / 0.1 %, clipped 7.3 / 4.4 %, hue error 1.8 / 0.1 deg, halo 2.5 / 0.8 % to 1.8 / 0.5 %
(70 px, as the phone), distance to the phone 6.7 / 6.3. In round two (render chain, old
candidate, phone result) the owner ranked the phone first, the render chain with the colour fix second and
the old candidate last (colour loss).

## Result

| Candidate | Pick | Why |
| --- | --- | --- |
| `det`: gain on in - m, m from the guide | start | same distance to the phone as `llf`, 3 ms for 12 MP, halo as large as the phone's |
| `llf`: local Laplacian | not used (colour loss in the check) | passes T-ART-2 at all values (halo at most 1.4 %, 1 px), 30 ms |
| wavelet equalizer | not built | no time in this round |

## Measured

Equal mean absolute change at edges, star and lines as the phone (all values: [local-measurement.md](local-measurement.md)):

| Value | Candidate | Strength | Halo over/under, width | Star contrast x | Noise x (sigma 10) | Distance mean/max | GPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 100 | phone | | 2.9 / -0.2 %, 70 px | 1.03 | 1.45 | | |
| | `det` | 1.25 | 2.5 / 0.8 %, 70 px | 1.02 | 1.87 | 6.7 / 58 | 3 |
| | `llf` | 0.65 | 1.4 / -0.3 %, 1 px | 1.02 | 1.58 | 6.8 / 61 | 30 |
| 50 | phone | | 1.6 / -0.1 %, 70 px | 1.02 | 1.21 | | |
| | `det` | 0.60 | 1.3 / 0.4 %, 27 px | 1.02 | 1.41 | 3.7 / 45 | 4 |
| | `llf` | 0.34 | 0.7 / -0.2 %, 0 px | 1.01 | 1.30 | 3.7 / 40 | 28 |

- **Strength:** `det` needs a gain 1 + s with s = 0.30, 0.60, 0.89, 1.25 at 25, 50, 75, 100; the measured
  small-signal gain is 1.09 to 1.45. The guide takes part of the detail near edges, so the gain has to be higher.
- **T-ART-2:** the phone fails it for 50 to 100 (width 70 px, overshoot to 2.9 %). `det` fails at 75 and
  100 (width 70 px), `llf` passes everywhere. The automated test for +100 keeps the overshoot limit and
  leaves out the width, like the phone.
- **Noise:** both amplify noise more than the phone (1.87 and 1.58 against 1.45 at 100), `det` most.
- **Preview and export:** `det` 0.33, `llf` 0.95 codes mean.
- **Licences:** new GPL-3.0-or-later code. The local Laplacian filter is not in
  the app, only in the bench (patent search: [local-measurement.md](local-measurement.md)).

## Open

- The phone still looks better on Definition +100 than the render chain; the colour loss is gone.
- The phone gives no gain to the dark noise patch; neither candidate has that rule yet.
- `llf` on the phone: R32F targets need EXT_color_buffer_float; cost on a mobile GPU is unknown.

## Questions for M3b

1. Is the phone's gain flat over frequency because it works on one guide layer (as `det`) or on a pyramid?
2. How does it keep the dark noise patch without gain: a threshold on the detail, or a mask by luminance?
