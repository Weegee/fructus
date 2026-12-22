# Sharpness decision (M3, plan step 13)

Status 2026-12-01: **in the chain** (step 13), not yet checked on the phone. Unsharp mask on the
luma of the sRGB-encoded colours, Gaussian radius relative to the output size, with the detail cut
to ±21 codes (candidate d). Final once own photos have been compared and the device test has run on
the phone.

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Signal | luma Y' of the encoded colours (weights `u_luma`), the change added to R, G and B | per channel is worse on coloured noise (5.6 against 3.9 codes RMS); linear light is worse everywhere (noise 5.4 against 2.5) |
| Radius | σ = 1.72 px × long edge of the output / 4032, Gaussian, taps to 3σ | preview at 2048 px matches the scaled export within 1.0 code RMS; a fixed 1.72 px gives 5.9 to 7.2 |
| Amount | 0.81, 1.79, 2.05, 2.21 at v 25, 50, 75, 100; linear between and down to 0 | measured points, nothing between them |
| Halo | detail `in − blur` cut to ±21 codes before the amount applies | halo at the 60/190 edge 0.29, 0.33, 0.34 of the contrast at v 50, 75, 100 (iPhone 0.29, 0.34, 0.36); noise gain stays within 4 % |
| Threshold | none | the iPhone amplifies noise fully (σ 10 noise ×2.76 at v 50); a threshold of 2 codes gives ×2.43 |

Shaders in the chain: `sharpen_encode.frag`, `sharpen_blur.frag` (twice), `sharpen.frag` in
`core/render/src/main/assets/shader/`; the scales are in `shader/sliders.json` (`sharpness`), the
mapping in `SliderMapping.kt` and `bench/slidermap.py`. Four passes, the result stays in RGBA16F
linear light for the output pass; at 0 they do not run. The candidates a, b and c remain in
`bench/candidates/spatial/` for the comparison.

## Measured

Against the four iPhone exports A45 to A48, after the same Display P3 and JPEG 4:2:0 round
trip; RMS in code steps, mean over v 25 to 100 (table and method: [spatial-measurement.md](spatial-measurement.md)):

| Candidate | noise | colour noise | steps | edge | halo over, v 100 | noise gain, v 100 | 12 MP |
| --- | --- | --- | --- | --- | --- | --- | --- |
| iPhone | | | | | 0.36 | 3.18 | |
| a luma | 2.53 | 3.85 | 3.50 | 5.45 | 0.49 | 3.11 | 6.6 ms |
| b per channel | 2.53 | 5.56 | 3.50 | 5.45 | 0.49 | 3.11 | 6.8 ms |
| c luma, halo limit 0.4 of the local range | 4.86 | 4.61 | 3.06 | 5.35 | 0.41 | 2.58 | 8.3 ms |
| **d luma, detail cut** | 2.72 | 3.85 | 3.02 | 5.31 | 0.34 | 3.05 | 6.8 ms |

Times: AMD RX 6800 XT on Mesa, four passes, median of nine; the phone is untested. The chain
(`spatial_ab.py sharpness`, candidate `chain`) gives the same table as candidate d to two decimals:
noise 2.72, colour noise 3.85, steps 3.02, edge 5.31, halo over 0.13, 0.29, 0.33, 0.35 at v 25 to 100,
noise gain 1.75, 2.66, 2.90, 3.05. Through the whole chain (upload, passes, read-back) a 12 MP
export costs under 10 ms more with Sharpness set (RX 6800 XT, Mesa; the phone is untested).
On the measured noise the model is the iPhone's within about 2.5 codes RMS, whose own noise
is 4 to 10 codes.

## Open

- **Fine, high-contrast structure is not an unsharp mask on the iPhone.** On the star, the
  1 px lines and the 15/240 edge every candidate is 11 to 30 codes off: the iPhone removes 1 px
  dark lines at v 50 and above (Michelson 0.99 to 0.07), softens the 15/240 edge and shows no
  bright halo at steps up to 64 codes. It looks like an edge-adaptive smoothing before the
  mask. All of this is measured on the synthetic targets. Whether it matters on photos cannot be
  told from the series: none of its own-photo exports has Sharpness set (detail gain 0.93 to 1.18
  against the untouched photo; a rendered Sharpness 25 gives 1.63 to 1.67). It needs two more
  iPhone exports, at Sharpness 50 and 100, of the one of the two own photos with more fine structure
  (6 % of its pixels have detail above 21 codes, 2 % for the other). Check of the existing exports (script outside the repository,
  run from its root): `LIBGL_ALWAYS_SOFTWARE=1 python3 -I ~/Bilder/fructus-messreihe/auswertung/offene-punkte/own_photos_sharpness.py .`
- Between v 0 and 25 and between the measured points the amount is interpolated.
- The cut of 21 codes is fitted by eye on one slanted edge (contrast 130); the halo at other
  contrasts follows from `amount × 21`, which the iPhone does not do at 225 (no halo).
- The luma weights: Rec. 601 on the codes gave 3.4 instead of 3.9 on colour noise in a NumPy
  check, not yet in the shader.
- Tiles: each tile is drawn with a margin of ⌈3σ⌉ + 1 px (12 px at 50 MP) and cut back; a tiled
  export equals a single pass byte for byte (test `test_tiled_export_equals_single_pass_for_the_spatial_sliders`).
- The order against step 12 is decided: the passes run after the geometry, on the output size, so
  the radius follows a crop and the preview at 2048 px follows from the relative radius.
- Each pass rounds to half floats itself; Mesa and this machine's GPU agree within 1 code in the
  8-bit result, within 0.005 in the linear one (tolerance `linearAbs` in `cases.json`).
