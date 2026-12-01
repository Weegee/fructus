# Point sliders, tone (M3 part 3)

Status 2026-12-01: **decided** for Black Point, Exposure, Brightness, Contrast, Highlights and
Shadows −; the colour handling of Brightness and Contrast is **open** (M3b). Shadows + is local
and has no effect yet. The colour sliders are in [point-colour.md](point-colour.md).

## Result

Each model reproduces the iPhone's grey ramp within 1.0 code step at all four measured values,
which is inside the target (the model error of [messreihe-ergebnis.md](../messreihe-ergebnis.md)
plus 1 step). Two shader passes, `exposure` and `tone`, replace the old exposure and contrast
passes; `sliders.json` holds every scale and table.

| Slider | Model in the shader | Grey error, max / mean (steps) | Colour error, mean (steps) |
| --- | --- | --- | --- |
| Black Point | c' = (c − b)/(1 − b) per linear channel, b = v/2000 | 0.59 / 0.26 | 0.5 to 0.7 |
| Exposure | c' = c·2^(v/50), hard clip per channel to the Display P3 range | 0.98 / 0.32 | 0.5 to 0.7 |
| Brightness + | cubic on c^(1/2.6), per channel, s = 0.139 at 50 and 0.257 at 100 | 0.92 / 0.36 | 5.5 to 8.9 |
| Brightness − | measured curve table (129 knots over the coded value), per channel | 0.99 / 0.17 | 11.4 to 12.6 |
| Contrast | S-curve on x = √Y, amplitude 1.70·v/100, applied as luminance gain | 0.59 / 0.27 | 7.8 to 14.8 |
| Highlights | curve table on the mean m of linear R, G, B, and a chroma gain s(m) | 1.00 / 0.15 | 0.5 to 3.8 |
| Shadows − | the same form as Highlights, own tables | 0.54 / 0.12 | 1.0 to 1.1 |

Values between the measured ones (±25, ±75) blend the neighbouring rows linearly, with the
identity at 0. They were not measured.

## Decisions

- **Order:** Black Point, Exposure, Highlights, Shadows −, Brightness, Contrast, then the colour
  sliders, then one hard clip. Black Point → Exposure → Brightness → Contrast is measured (pairs
  B01 to B04, grey error ≤ 1.2 steps, except B03 below). Highlights and Shadows act on the
  mean of the channels and were measured alone; their place before Brightness is not measured.
- **Clip:** after Exposure and at the end of the tone pass, per channel, to the Display P3 range,
  also for sRGB sources (Exposure ≥ +50 is 3 to 6 steps off colours without it). A source in
  Display P3 clips in its own primaries (`Primaries`).
- **Brightness per channel, not as luminance gain:** on the 42 colour patches the per-channel
  curve is better at every value (mean over patches of the largest channel error, Brightness
  −100: 25 against 68 steps; +50: 11 against 13) and a luminance gain crushes saturated blues.
  Contrast stays a luminance gain; per channel it is worse (−100: 48 against 22).
- **Tables as uniforms:** `vec4 u_curve[129]` and `vec4 u_chroma[33]` (162 vectors; ES 3 needs
  at least 224). No extra texture. A stage whose bit is clear costs nothing; with no point
  slider set both passes copy the pixel.
- **Banding (T-ART-1):** on a 0–255 ramp, with the app's dither, every point slider at ±100 keeps
  at least 224 distinct codes and a largest step of at most 4. Four cases cannot, as on the
  iPhone, because they shrink the range: Exposure −100 (138 codes), Exposure +100 (the iPhone: step 7), Black Point
  −100 (194) and Contrast −100 (213, step 8). The test fixes the iPhone's numbers as floors
  there; we reach 138, 232 with step 4, 195 and 223 with step 6.

## Remaining uncertainty

- Exposure with Black Point (B03, +50 and +50): 3.0 steps max, 0.8 mean at the clip knee; the
  gain there is 1/(1 − b) larger than the model says (2.10 against 2.05). One data point; open.
- Contrast and Brightness colours (above, last column); the iPhone fits neither form.
- Highlights chroma s(m) is a cubic fitted per measured value; its largest errors (up to 27
  steps) are in dark channels of saturated patches, where one linear step is many code steps.
- Results are Mesa and half float; a GPU may differ by a few half-float steps (the references
  allow 2, two cases 8).

## Open for M3b

Colour handling of Brightness and Contrast (binary analysis of the Photos filters); the 1/(1 − b)
factor with Exposure; measurements at ±25 and ±75. Shadows + needs the local pass: step 6 of
the chain is free, and stage bit 2 of `tone` is already Shadows −.

Evidence and commands: [point-messung.md](point-messung.md).
