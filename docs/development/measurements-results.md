# iPhone slider measurements: result

Result: all 80 test-image edits of the measurement series came back and were matched. Five
sliders follow a closed formula within 2 code steps, two more a measured curve table, and the
six spatial sliders a model with radius and strength. The order of the sliders is fixed, and iOS
edits absolute linear light at least as wide as Display P3. This settles item 10.4-10 of the
[device probe report](device-probe.md). The models that came out of it are in
[decisions/point-tone.md](decisions/point-tone.md) and [point-colour.md](decisions/point-colour.md);
the table below is the first reading of the series, the later models replace its colour rows.

Measured in the Photos app of an iPhone 15 Pro with iOS 26.5 on 2026-11-30, one edit per image, as in
[measurements.md](measurements.md). Everything below is inferred from the images, not documented by
Apple. Numbers, curve tables, plots and filter recipes: [measurements-evidence.md](measurements-evidence.md).

## Terms

- **v**: slider value, −100 to +100; Sharpness, Definition and Noise Reduction 0 to 100.
- **Y**: linear luminance of the input; **Y_out**: of the result. **Code**: 8-bit sRGB-encoded
  value, 0 to 255; **steps**: code steps of the error.
- **Model error**: largest difference between model and measurement over all measured values,
  in steps, on the grey wedge (colour sliders: on the colour patches).
- **Local mean m**: Gaussian blur of the input codes; σ in pixels of the 4032 × 3024 test image.
- **Point operation**: the same input gives the same output anywhere in the image.

## Sliders

| Slider | What iOS does | Model error | Start for Fructus |
| --- | --- | --- | --- |
| Exposure (Belichtung) | point operation: linear gain 2^(v/50) per channel, hard clip, no shoulder | 1.0 | the existing exposure pass with EV = v/50 |
| Black Point (Schwarzpunkt) | point operation on each linear channel c: c_out = (c − b)/(1 − b), b = v/2000 | 0.5 | as measured |
| Contrast (Kontrast) | point operation: S-curve on x = √Y around Y = 0.25: x_out = x + 1.70·(v/100)·x(1 − x)(2x − 1), clipped to 0 to 1 | 0.6 on grey | replaces the current power curve around 18.45 % grey ([rendering.md](rendering.md)) |
| Brightness (Helligkeit) | point operation; +: cubic on Y^(1/2.6) (formula in the evidence); −: stronger, −100 turns codes below 100 black | 0.9 (+) on grey | + as formula, − as the curve table |
| Highlights (Glanzlichter) | point operation, curve table; +100 raises code 200 by 12 and pulls white down to 231 | 0.5 | a 1-D curve table |
| Shadows (Schatten) | +: local, out = m + a(m) + k(m)·(in − m), σ ≈ 120 px; −: point operation, curve table | about 6 (+), 0.5 (−) | proposal: tone equalizer on a guide with radius 120 px; k and a tables in the evidence |
| Brilliance (Brillanz) | local, same form as Shadows +, σ ≈ 120 px, no halo at edges | about 6 | local tone curves on the same guide |
| Definition (Auflösung) | local contrast, σ ≈ 170 px, gain on in − m of 1 + 0.003…0.0045·v | not fitted | detail layer of the guide |
| Sharpness (Schärfe) | unsharp mask, σ 1.38 px (1.72 px on the test targets, lowered for photos); amount 0.81, 1.79, 2.05, 2.21 at v 25, 50, 75, 100 | not fitted | unsharp mask; iOS probably per channel |
| Noise Reduction (Störungen reduzieren) | edge-preserving, adapts to the noise amplitude; chroma noise drops more than luma | not fitted | wavelet or bilateral with a noise threshold |
| Vignette | circle around the centre, gain on linear light with a cosine ramp; formula in the evidence | not fitted | a circle, not a superellipse |
| Saturation (Sättigung) | point operation; −: mix with the plain mean of linear R, G, B with factor 1 + v/100; +: gain per colour, hue kept | 1.9 (−) | − as measured; + open |
| Vibrance (Lebendigkeit) | point operation: mix with the linear RGB mean, gain per colour falls with saturation, skin hues about 1.1 at +100 | median 2 | the same linear mix with a saturation and skin weight; an Oklch gain would turn blues by 9 to 13° |
| Warmth (Wärme), Tint (Farbton) | point operation; shifts colours but keeps exact greys; no white-balance model fits | 5 to 13 mean | open |

On colours, Contrast and Brightness fit neither per channel nor as a luminance gain (best:
luminance gain, 7.8 steps mean at Contrast +50). Later formulas for both fit within 1 step mean.

## Order and working space

- The order in which the sliders are set does not matter: B01 and B02, the same pair in reverse
  order, agree within 0.15 steps mean, 3.3 max.
- The chain is Black Point → Exposure → Brightness → Contrast, each pair tested in both orders
  (B01, B03, B04). Where Brightness sits relative to Exposure is open. Warmth acts before Exposure
  (B08) and before Black Point (an export of A39); the other colour sliders come after the tone
  sliders.
- Exposure on the Display P3 copy equals the absolute gain with a clip per channel to the P3
  range (0.35 steps mean), the same as on the sRGB image. iOS does not work on the file's own
  code values. Every export is Display P3, JPEG with 4:2:0 chroma.

## Filters

All nine filters are point operations, with no local part. Each was recovered as a 33³ table;
the method's own error, checked on synthetic data, is 0.05 to 0.17 ΔE_ok×100 mean. A recipe of
tone curve, chroma and hue per 12 hue sectors, white balance and channel mixer reproduces the
tables within 0.64 to 3.6 mean; Mono and Silvertone are linear-light channel mixes. The tables
stay outside the repository; the recipes in the evidence feed the filter milestone M8.

## References for the acceptance tests

T-ART-1 checks banding on the smooth ramps of the test image, T-ART-2 halos at hard edges for
Highlights, Shadows, Brilliance and Definition.

| Measure | iPhone at ±100 | Proposed pass for Fructus |
| --- | --- | --- |
| Distinct codes on the full 0–255 ramp (original 256) | 227 to 256 | at least 224 |
| Largest code step on that ramp (original 1) | 2, Shadows ±100 and Brilliance +100: 4 | at most 4 |
| Overshoot at the slanted 60/190 edge | 0 % Highlights, Shadows −, Definition; 1.5 % Brilliance; 4 % over 15–30 px Shadows +100 | at most 2 % of the edge contrast (5 % for Shadows +), width at most 30 px |

Sharpness is not part of T-ART-2: its halo at large edges reaches 0.4 of the contrast on the
iPhone too.

## Open, for the binary analysis M3b

Most important first:

1. Warmth and Tint: the operation that keeps exact greys, and its weight near grey (settled).
2. Saturation +: the gain per colour, and why the mean grey changes by a factor of 0.74 to 1.80 (settled).
3. Contrast and Brightness on colours (settled).
4. The guide of the local sliders (bilateral grid or pyramid); about 6 steps remain after the
   Shadows + and Brilliance models.
5. Brightness −: the curve family (settled: the same curve as +, with the opposite sign).
6. Vibrance +50 and +100: median gain 1.12 and 1.13, largest 1.81 and 2.36. Both values were
   set correctly on the phone, so the effect saturates above +50 (settled: the gain falls with the saturation of the colour).
7. Noise Reduction threshold; Sharpness at pixel-aligned steps and between 25 and 50.
8. Filters: strength below the default, working space, the Noir mix.

Values between the measured steps (±25, ±75) are interpolated, not measured.

## Run the evaluation again

Needs Python 3 with numpy, Pillow and matplotlib.

```sh
python3 -I bench/measurements/analysis.py measure --manifest MANIFEST --out OUTDIR RESULTS...
python3 -I bench/measurements/analysis.py fit OUTDIR/measured.json --out OUTDIR/curves.json --plots OUTDIR/plots
```

- MANIFEST: `manifest.json` that `bench/measurements/testimages.py` wrote next to the test images,
  kept in the folder `fructus-measurements` under Pictures (Bilder).
- RESULTS: the folders unpacked from `measurements-results.zip`, the export from the iPhone;
  leave out the folder with own photos.
- OUTDIR: a new folder outside the repository. `measure` writes `measured.json` and `lut/`,
  `fit` prints the table and writes `curves.json` and three PNGs; copy the PNGs to
  `docs/development/measurements/` when they change.
