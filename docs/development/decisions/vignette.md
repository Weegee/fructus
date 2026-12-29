# Vignette decision (M3, plan step 14)

Status 2026-12-29: **in the chain** (step 14), rendering checked on the phone, GPU time not
measured there. A circle around the centre with the measured cosine ramp, a gain on linear light
after the crop, dithered output. The plan's superellipse is not needed.

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Shape | circle in pixels, r = distance / half diagonal | error against the iPhone at most 2.5 codes (RMS 0.14 to 0.62); an ellipse that follows the aspect ratio is 6.8 to 12.2 off |
| Ramp | w = (1 − cos(π t)) / 2, t = (r − r0) / (r1 − r0) | a refit of strength, r0 and r1 to the iPhone profile keeps the table values (strength within 0.02) |
| v > 0 | darkens: g = 1 − A·w | A 0.83 at +50, 0.955 at +100; r0 0.47 and 0.46, r1 1.06 and 1.00 |
| v < 0 | brightens: g = 2^(E·w) | E 2.2 at −50, 2.5 at −100; r0 0.63 and 0.62, r1 1.16 and 1.12 |
| Between | linear between the measured points; below ±50 the strength falls linearly to 0, r0 and r1 stay | nothing is measured there |
| Where | after crop and straightening, in linear light, centre and diagonal of the whole output; a tile gets `u_full` and `u_origin` | a tile gives the same bytes as the whole (test) |
| Output | the chain's dither of one 8-bit step | see below |

Shader: `core/render/src/main/assets/shader/vignette.frag` (the circle only; the ellipse of the
comparison stays in `bench/candidates/spatial/vignette.frag`). The measured points are in
`shader/sliders.json` (`vignette`), the mapping from slider to A or E, r0, r1 in `SliderMapping.kt`
and `bench/slidermap.py`. At 0 the pass does not run.

## Measured

Against A57 to A60 on the flat background, per radius bin (method and tables:
[spatial-measurement.md](spatial-measurement.md)):

| v | circle max / RMS | ellipse max / RMS |
| --- | --- | --- |
| −100 | 2.49 / 0.62 | 9.30 / 3.54 |
| −50 | 1.13 / 0.34 | 6.80 / 2.46 |
| +50 | 0.59 / 0.14 | 7.55 / 2.63 |
| +100 | 2.53 / 0.55 | 12.15 / 4.17 |

Through the shared chain (`spatial_ab.py vignette`, shape `chain`): −100 2.45 / 0.60, −50 1.09 / 0.33,
+50 0.60 / 0.15, +100 2.54 / 0.55.

**Banding (T-ART-1):** flat grey 40, 118 and 200 at v −100, +50 and +100, 2048 × 1536. With
dither the error after averaging 8 × 8 pixels is 0.03 to 0.04 code steps (0.04 to 0.16 without)
and neighbours differ by one code at most (two once, at 200 and +100). The quantisation
pattern is gone with dither; without it the bands are the visible contours. **GPU time:**
0.9 to 1.1 ms for 12 MP on the RX 6800 XT. The same test runs in the chain on flat grey
(`bench/tests/test_point_sliders.py`, `VignetteBandingTest`, 1536 × 2048 at v −100 and +100): with dither the
error after averaging 8 × 8 pixels stays under 0.06 code steps and neighbours differ by at most 2.

On the phone (Pixel 8 Pro, Mali-G715) the reference cases, Vignette among them, match Mesa within
the tolerances of `bench/reference/cases.json`: probe 10.4-11 in [device-probe.md](../device-probe.md),
and again with the device tests of 2026-12-22. The banding test above ran on Mesa only.

## Open

- The shape between the measured points (±25, ±75) is interpolated, not measured.
- The largest error (2.5 codes at ±100) sits where the ramp is steepest; whether the cosine is
  exactly the iPhone's ramp or only close is not known.
- Tested only on flat grey; the iPhone's behaviour on strongly coloured corners is not measured.
- The GPU time on the phone is not measured; the visual check on photos is the owner's.
