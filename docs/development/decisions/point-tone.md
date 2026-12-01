# Point sliders, tone (M3 part 3)

Status 2026-12-01: **decided** for Black Point, Exposure, Highlights and Shadows −;
Brightness and Contrast use a **model from the analysis notes** (formulas for the iPhone's behaviour)
that fits greys and colours. Shadows + is local ([shadows-brilliance.md](shadows-brilliance.md)). The colour sliders are in
[point-colour.md](point-colour.md).

## Result

Each model reproduces the iPhone's grey ramp within 1.0 code step at all four measured values,
which is inside the target (the model error of [measurements-results.md](../measurements-results.md)
plus 1 step). Two shader passes, `exposure` and `tone`, hold them; `sliders.json` holds every
scale and table.

| Slider | Model in the shader | Grey error, max / mean (steps) | Colour error, mean (steps) |
| --- | --- | --- | --- |
| Black Point | c' = (c − b)/(1 − b) per linear channel, b = v/2000 | 0.59 / 0.26 | 0.5 to 0.7 |
| Exposure | c' = c·2^(v/50), hard clip per channel to the Display P3 range | 0.98 / 0.32 | 0.5 to 0.7 |
| Brightness | high-key curve H blended in with strength v: out = c + v·(H(c) − c), negative v extrapolates; one formula for both signs | 0.64 / 0.26 (+), 0.55 / 0.23 (−) (old 0.92, 0.99) | 0.56 to 0.80 (old 5.5 to 12.6) |
| Contrast | S-curve on √c with strength m = 3.4·v, two forms mixed by colourfulness | 0.59 / 0.27 (the same) | 0.55 to 0.95 (old 7.8 to 14.8) |
| Highlights | curve table on the mean m of linear R, G, B, and a chroma gain s(m) | 1.00 / 0.15 | 0.5 to 3.8 |
| Shadows − | the same form as Highlights, own tables | 0.54 / 0.12 | 1.0 to 1.1 |

Highlights and Shadows − blend the neighbouring table rows linearly at ±25 and ±75, with the
identity at 0. Those values were not measured; Brightness, Contrast and the other formulas scale
with the slider.

## The formulas of Brightness and Contrast

Both work in extended linear sRGB on the colour clamped to 0..1; what lies outside passes through.

- **Brightness.** With y the mean of the three channels: y2 = √(1 − (y − 1)²), averaged with its
  smoothstep; c3 = c·y2/y, then mixed with √(1 − (c − 1)²) by 0.7·√y2; H = mix(c, c3, √y). The
  strength is v = slider/100, so Brightness − is the same curve with the opposite sign, not a
  separate family. The measured curve table of Brightness − (129 knots) is gone: the formula
  fits better at every value.
- **Contrast.** With y the square root of the mean, q = y(1 − y) and s = √c, two S-curves pivot
  about 0.5 with strength m·q: A shifts each channel, s + m·q·(s − 0.5); B adds the luma-weighted
  offset m·q·(0.299 s_R + 0.587 s_G + 0.114 s_B − 0.5) to all three. The result is mixed A to B
  with weight 0.8 + Σ(c_k − y)², then squared. The weight grows with the colourfulness, so
  saturated colours follow the luma-driven form more. For greys A and B are the same, so the grey
  fit is that of the old single curve.

## Decisions

- **Order:** Warmth and Tint, Black Point, Exposure, Highlights, Shadows −, Brightness, Contrast,
  Saturation, Vibrance, then one clip. Black Point → Exposure → Brightness → Contrast is measured
  (pairs B01 to B04, grey error ≤ 1.2 steps, except B03 below); the notes order the same sliders
  differently inside the phone's pipeline, but the pairs fit ours, so it stays. Highlights and
  Shadows act on the mean of the channels and were measured alone; their place before Brightness
  is not measured.
- **One clip, at the end:** the values below 0 and above 1 that Exposure and Black Point make
  stay in the image (RGBA16F holds them) until the tone pass clips per channel to the Display P3
  range, also for sRGB sources. Clipping after Exposure, as the first version did, made Contrast
  after Exposure +50 up to 62 steps wrong on saturated patches; without it B01 and B02 are 5.3
  steps at most (mean 0.57). The tone pass runs for this clip alone when Exposure or Black Point
  is set (stage bit `clip`). The local passes between the two read the unclipped values: they
  limit a gain so that no channel passes 1.
- **Tables as uniforms:** `vec4 u_curve[129]` and `vec4 u_chroma[33]` (162 vectors; ES 3 needs
  at least 224) for Highlights and Shadows −; the slot of Brightness − is no longer used. No
  extra texture. A stage whose bit is clear costs nothing; with no point slider set both
  passes copy the pixel.
- **Banding (T-ART-1):** on a 0–255 ramp, with the app's dither, every point slider at ±100 keeps
  at least 224 distinct codes and a largest step of at most 4. Four cases cannot, as on the
  iPhone, because they shrink the range: Exposure −100 (138 codes), Exposure +100 (the iPhone: step 7), Black Point
  −100 (194) and Contrast −100 (213, step 8). The test fixes the iPhone's numbers as floors
  there; we reach 138, 232 with step 4, 195 and 223 with step 6.

## Remaining uncertainty

- Exposure with Black Point (B03, +50 and +50): 3.0 steps max, 0.8 mean at the clip knee; the
  gain there is 1/(1 − b) larger than the model says (2.10 against 2.05). One data point; open.
- The largest colour errors of Brightness (−50: 14.6 steps) and Contrast (−100: 12.5) sit on single
  saturated primaries near the clip; the means are below 1.
- Highlights chroma s(m) is a cubic fitted per measured value; its largest errors (up to 27
  steps) are in dark channels of saturated patches, where one linear step is many code steps.
- Results are Mesa and half float; a GPU may differ by a few half-float steps (the references
  allow 2, two cases 8).

## Open

The 1/(1 − b) factor with Exposure; measurements at ±25 and ±75; the colour error of Highlights and
Shadows − (up to 27 steps on single patches, mean 1 to 3.8), for which the notes give a formula
that was not tried; the place of Highlights and Shadows − relative to Brightness.

Evidence and commands: [point-measurement.md](point-measurement.md).
