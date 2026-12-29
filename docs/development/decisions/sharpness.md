# Sharpness decision (M3, plan step 13)

Status 2026-12-29: **in the chain** (step 13), rendering checked on the phone, GPU time not
measured there. Unsharp mask on the luma of the sRGB-encoded colours, Gaussian radius relative to
the output size, with the detail cut to ±21 codes (candidate d). On a photo with fine structure it
sharpens more than the iPhone (see Open); final once that is settled.

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Signal | luma Y' of the encoded colours (weights `u_luma`), the change added to R, G and B | per channel is worse on coloured noise (5.6 against 3.9 codes RMS); linear light is worse everywhere (noise 5.4 against 2.5) |
| Radius | σ = 1.38 px × long edge of the output / 4032, Gaussian, taps to 3σ | closer to the iPhone on a photo (see Radius); preview at 2048 px matches the scaled export within 1.0 code RMS, a fixed 1.38 px gives 4.7 to 5.8 |
| Amount | 0.81, 1.79, 2.05, 2.21 at v 25, 50, 75, 100; linear between and down to 0 | measured points, nothing between them |
| Halo | detail `in − blur` cut to ±21 codes before the amount applies | halo at the 60/190 edge 0.29, 0.33, 0.34 of the contrast at v 50, 75, 100 (iPhone 0.29, 0.34, 0.36); noise gain at v 25 to 100 is 3.9 to 5.7 % below the iPhone's |
| Threshold | none | the iPhone amplifies noise fully (σ 10 noise ×2.76 at v 50); a threshold of 2 codes gives ×2.43 |

Shaders in the chain: `sharpen_encode.frag`, `sharpen_blur.frag` (twice), `sharpen.frag` in
`core/render/src/main/assets/shader/`; the scales are in `shader/sliders.json` (`sharpness`), the
mapping in `SliderMapping.kt` and `bench/slidermap.py`. Four passes, the result stays in RGBA16F
linear light for the output pass; at 0 they do not run. The candidates a, b and c remain in
`bench/candidates/spatial/` for the comparison.

## Radius

1.72 px was measured on the synthetic targets. Since 2026-12-29 the chain uses 1.38 px, because
on a photo with fine structure the larger radius sharpens too much (see Open). Amount and cut are
unchanged. The chain at 1.38 px against A45 to A48: noise 2.73, colour noise 3.79, steps 2.65,
edges 5.20, star 29.37, lines 11.29 (at 1.72 px: 2.72, 3.85, 3.02, 5.31, 29.57, 11.35). Halo over
is the same; noise gain at v 25 to 100 is 1.73, 2.62, 2.86, 3.00 (1.72 px: 1.75, 2.66, 2.90,
3.05; iPhone: 1.80, 2.76, 3.02, 3.18). The phone checks so far ran at 1.72 px.

Other ways to damp fine structure, tried on the same day in a NumPy model of the chain (not
kept). RMS on the photo at Sharpness 50 / 100, and the noise figure of the table (limit: 0.2
codes above 2.72):

| Change | photo RMS | noise | Result |
| --- | --- | --- | --- |
| none (σ 1.72) | 5.75 / 7.21 | 2.72 | baseline |
| **σ 1.38** | 5.43 / 6.82 | 2.74 | taken |
| 3×3 median before the mask, partly or fully | 5.77 to 8.02 / 7.14 to 9.21 | 3.17 to 17.65 | noise |
| range-weighted 3×3 smoothing before the mask | 5.95 to 6.74 / 7.39 to 8.01 | 7.76 to 15.65 | noise |
| amount × 0.8 or 0.9 | 5.45 to 5.48 / 6.66 to 6.81 | 3.11 to 3.85 | noise |
| soft cut 28 × tanh(detail / 28) | 5.37 / 6.88 | 2.92 | at the limit, a second shader change |
| less gain where the neighbourhood is busy | 5.74 to 6.50 / 7.12 to 7.59 | 2.72 to 2.76 | photo barely better or worse |

## Measured

The figures in this section are at σ 1.72; for the radius now in use see Radius.

Against the four iPhone exports A45 to A48, after the same Display P3 and JPEG 4:2:0 round
trip; RMS in code steps, mean over v 25 to 100 (table and method: [spatial-measurement.md](spatial-measurement.md)):

| Candidate | noise | colour noise | steps | edge | halo over, v 100 | noise gain, v 100 | 12 MP |
| --- | --- | --- | --- | --- | --- | --- | --- |
| iPhone | | | | | 0.36 | 3.18 | |
| a luma | 2.53 | 3.85 | 3.50 | 5.45 | 0.49 | 3.11 | 6.6 ms |
| b per channel | 2.53 | 5.56 | 3.50 | 5.45 | 0.49 | 3.11 | 6.8 ms |
| c luma, halo limit 0.4 of the local range | 4.86 | 4.61 | 3.06 | 5.35 | 0.41 | 2.58 | 8.3 ms |
| **d luma, detail cut** | 2.72 | 3.85 | 3.02 | 5.31 | 0.34 | 3.05 | 6.8 ms |

Times: AMD RX 6800 XT on Mesa, four passes, median of nine; not measured on the phone. The chain
(`spatial_ab.py sharpness`, candidate `chain`) gives the same table as candidate d to two decimals:
noise 2.72, colour noise 3.85, steps 3.02, edge 5.31, halo over 0.13, 0.29, 0.33, 0.35 at v 25 to 100,
noise gain 1.75, 2.66, 2.90, 3.05. Through the whole chain (upload, passes, read-back) a 12 MP
export costs under 10 ms more with Sharpness set (RX 6800 XT, Mesa; not measured on the phone).
On the measured noise the model is the iPhone's within about 2.5 codes RMS, whose own noise
is 4 to 10 codes.

On the phone (Pixel 8 Pro, Mali-G715) the reference cases, Sharpness among them, match Mesa within
the tolerances of `bench/reference/cases.json`: probe 10.4-11 in [device-probe.md](../device-probe.md),
and again with the device tests of 2026-12-22.

## Open

- **Fine, high-contrast structure is not an unsharp mask on the iPhone.** On the star, the
  1 px lines and the 15/240 edge every candidate is 11 to 30 codes off: the iPhone removes 1 px
  dark lines at v 50 and above (Michelson 0.99 to 0.07), softens the 15/240 edge and shows no
  bright halo at steps up to 64 codes. It looks like an edge-adaptive smoothing before the
  mask. These figures are from the synthetic targets.
- **On photos it matters: the chain sharpens more than the iPhone.** Measured on an own photo with
  fine structure (6.19 % of its pixels have detail above 21 codes), exported at Sharpness 50 and 100.
  The file names do not say which export is which; the one with less detail is taken as 50.

  | Sharpness | detail gain, iPhone | chain | flat areas, iPhone | chain | RMS, all | RMS, fine structure |
  | --- | --- | --- | --- | --- | --- | --- |
  | 50 | 1.99 | 2.21 | 2.47 | 2.70 | 5.5 | 18.3 |
  | 100 | 2.16 | 2.48 | 2.81 | 3.13 | 6.9 | 23.7 |

  Gains are against the untouched photo, with the detail taken as luma minus its Gaussian blur at
  1.72 px (at 4032 px, not the radius now in use): the detail gain is the ratio of the median
  detail outside flat areas, flat areas the ratio of its standard deviation where the original's
  detail is below 4 codes. RMS is in luma code steps against the export, after JPEG 4:2:0 and with the mean offset removed; fine structure
  is where the original's luma differs from its 2.4 px Gaussian blur by more than 21 codes.
  At σ 1.72 the chain had detail gains of 2.37 and 2.66 and an RMS of 5.8 and 7.3. Most of the gap
  in fine structure is still there, and one photo is all it was fitted on. Check (scripts
  and photo outside the repository, run from its root), for the gains and the RMS:
  `LIBGL_ALWAYS_SOFTWARE=1 python3 -I ~/Bilder/fructus-messreihe/export/nachtrag-2026-12-28/sharp.py .` and the
  same with `sharp_rms.py`.
- Between v 0 and 25 and between the measured points the amount is interpolated.
- The cut of 21 codes is fitted by eye on one slanted edge (contrast 130); the halo at other
  contrasts follows from `amount × 21`, which the iPhone does not do at 225 (no halo).
- The luma weights: Rec. 601 on the codes gave 3.4 instead of 3.9 on colour noise in a NumPy
  check, not yet in the shader.
- Tiles: each tile is drawn with a margin of ⌈3σ⌉ + 1 px (10 px at 50 MP) and cut back; a tiled
  export equals a single pass byte for byte (test `test_tiled_export_equals_single_pass_for_the_spatial_sliders`).
- The order against step 12 is decided: the passes run after the geometry, on the output size, so
  the radius follows a crop and the preview at 2048 px follows from the relative radius.
- Each pass rounds to half floats itself; Mesa and this machine's GPU agree within 1 code in the
  8-bit result, within 0.005 in the linear one (tolerance `linearAbs` in `cases.json`).
