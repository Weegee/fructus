# Noise Reduction decision (M3)

Status 2026-12-01: **decided after the visual check; in the render chain (step 2)**. A trous wavelet shrinkage
with a local noise level (`wav`). Non-local means with a small window (`nlm`) does not reach the phone's
strength without losing detail.

## Visual check (2026-12-01, blind, owner)

Noise +100: the phone best, `nlm` worst, `wav` in between. The chain port works on RGBA16F targets with
rounding in every pass and fits colours that leave the range back towards grey at constant luminance
instead of a per-channel clamp. On the real test image the chain differs from the candidate by 0.005 codes
on average (0.007 % of the pixels by more than 2 codes). The wavelet needs 64 px around a tile, so a tile
reads that much more of the source (`preMargin`).

## Result

| Candidate | Pick | Why |
| --- | --- | --- |
| `wav`: 5-level a trous wavelet, soft threshold from the local noise level | pick | hits the sigma 4 target at all four values by calibration and the sigma 10 target within 0.04 from 50 on; keeps the star at 0.93 to 0.97 |
| `nlm`: 3 x 3 patch, 11 x 11 window | no | reaches 0.29 and 0.14 at 25 and 50, but not 0.10 and 0.07 at 75 and 100; at the limit of the range the star falls to 0.29 |

## Measured

Remaining noise (after / before, standard deviation of the code); strength calibrated on the sigma 4 patch
(all values: [lokal-messung.md](lokal-messung.md)):

| Value | Candidate | Luma s4 | Luma s10 | Dark s6 | RGB8 luma | RGB8 chroma | Star x | GPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 25 | phone | 0.29 | 0.57 | 0.26 | 0.29 | 0.15 | 1.00 | |
| | `wav` | 0.29 | 0.28 | 0.29 | 0.28 | 0.15 | 0.97 | 17 |
| | `nlm` | 0.29 | 0.28 | 0.28 | 0.58 | 0.51 | 1.00 | 16 |
| 100 | phone | 0.07 | 0.11 | 0.09 | 0.09 | 0.05 | 0.98 | |
| | `wav` | 0.07 | 0.07 | 0.10 | 0.07 | 0.02 | 0.93 | 15 |
| | `nlm` | 0.10! | 0.10 | 0.10 | 0.10 | 0.10 | 0.29 | 16 |

- **Phone's behaviour:** the sigma 10 patch keeps 0.57 at 25, more than sigma 4 (0.29): the phone does not
  scale with the noise level at low values. `wav` removes both equally; this is a difference, not an error of
  the calibration.
- **Chroma:** `wav` removes more chroma noise than the phone from 50 on (0.05 against 0.11); the factor 1.4 over
  luma fits at 25 only. `nlm` removes less chroma (0.51 at 25).
- **Edges and lines:** no halo (0.0 / 0.0 %); the star contrast falls to 0.93 for `wav` at 100.
- **Estimate:** the local noise level is 1.408 times the local mean of the finest wavelet level, in an 11 x 11
  window, capped at 12.75 codes; only tested on white Gaussian test noise.
- **Preview and export:** 1.1 (`wav`) and 2.6 (`nlm`) codes mean: the noise of a downscaled image is not that
  of the original, so strength refers to the export resolution.
- **Licences:** new GPL-3.0-or-later code; ideas from the a trous wavelet and non-local means papers.

## Open

- Visual check of `blatt-NRD+100`: pending.
- Photographic noise (signal dependent, correlated): not tested; no own photos in this round.
- Chroma factor per value: 1.4 fits 25, the phone's chroma falls more slowly than ours.
- On the phone the estimate and the 5 levels cost memory (RGBA32F at 12 MP is 193 MB per level).

## Questions for M3b

1. Why does the phone keep more noise on the sigma 10 patch at value 25 than on sigma 4?
2. Does it estimate the noise level once per image or locally?
