# iPhone slider measurements: evidence

Evidence for [measurements-results.md](measurements-results.md), which also defines the terms. All
values are inferred from the result images of 2026-11-30; errors are in code steps.

## Data and method

- The 80 test-image edits came back without `.AAE` files; the reader matched each by the block
  code printed in the image. The optional own-photo block E is not evaluated: 9 of its 10 edits
  came back, and nothing tells them apart without `.AAE` files.
- All results are Display P3 JPEG with 4:2:0 chroma, also for sRGB originals. Each result is
  compared with its original after both are converted to linear light in sRGB primaries,
  unclipped.
- Point sliders use the large patches of the test image: the 64-step grey wedge, the 24-patch
  chart and 18 saturated patches. Single pixels of the HaldCLUT are off by 10 to 28 steps even
  for point operations, because 4:2:0 chroma also moves the luminance computed from RGB.
- Filters: a 33³ table fitted to all 3 million HaldCLUT pixels with a model of the 2×2 chroma
  averaging and the decoder's upsampling.
- Spatial sliders: profiles across edges and regions, edge spread functions on the slanted
  edge, the noise patches, and the flat background for the vignette.

## Tone sliders

![Exposure, Black Point, Contrast and Brightness: measured wedge steps as dots, models as lines](measurements/tone.png)

| Slider and parameter | −100 | −50 | +50 | +100 | Model error |
| --- | --- | --- | --- | --- | --- |
| Exposure: fitted EV | −2.000 | −0.996 | +0.991 | +1.999 | 0.98 |
| Black Point: b | −0.0500 | −0.0251 | +0.0249 | +0.0500 | 0.50 |
| Contrast: factor (pivot x = 0.500) | 1.698 | 1.701 | 1.701 | 1.702 | 0.56 |
| Brightness +: s | | | 0.139 | 0.257 | 0.91 |

- **Exposure on colours**: absolute gain, then a clip per channel to the P3 range: 0.27 to 0.43
  steps mean.
- **Black Point on colours**: per channel 0.5 to 0.6 steps mean; a gain on luminance, the mean
  or the maximum gives 13 to 24.
- **Contrast in other domains**: sRGB-encoded codes 2.5 to 10.9, L* 3.2 to 13.7, linear light
  14.6 to 28.3 max error. On colours: per channel 16.5, luminance gain 7.8, mean gain 11.3 steps
  mean at +50.
- **Brightness +**: x = Y^(1/2.6), x_out = x + s·x(1 − x)(1 + 2.6x), Y_out = x_out^2.6.
- **Brightness −**: no common form; single fits per value (cubic in Y^(1/g) with coefficients
  c1, c2) give 1.07 at −100 and 1.99 at −50. Use the curve table below.
- **Highlights**: residual 0.3 to 0.5 given the input code alone, in every part of the image;
  no halo.
- **Shadows −**: residual 0.5 given the input code alone.

### Curve tables

Output code on the 21-step grey wedge; input codes in the first row.

| Input | 0 | 13 | 26 | 38 | 51 | 64 | 76 | 89 | 102 | 115 | 128 | 140 | 153 | 166 | 178 | 191 | 204 | 217 | 230 | 242 | 255 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Brightness −100 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 21 | 41 | 58 | 77 | 98 | 117 | 138 | 160 | 183 | 207 | 229 | 255 |
| Brightness −50 | 0 | 8 | 16 | 25 | 33 | 43 | 52 | 62 | 73 | 85 | 97 | 109 | 123 | 137 | 151 | 167 | 183 | 201 | 219 | 236 | 255 |
| Highlights −100 | 0 | 13 | 26 | 38 | 50 | 63 | 74 | 85 | 96 | 107 | 116 | 125 | 133 | 142 | 149 | 159 | 171 | 187 | 210 | 238 | 255 |
| Highlights −50 | 0 | 13 | 26 | 38 | 50 | 63 | 74 | 85 | 97 | 108 | 119 | 128 | 139 | 149 | 160 | 173 | 187 | 204 | 225 | 248 | 255 |
| Highlights +50 | 0 | 13 | 26 | 38 | 52 | 66 | 79 | 94 | 109 | 124 | 140 | 155 | 171 | 186 | 199 | 213 | 224 | 232 | 235 | 231 | 216 |
| Highlights +100 | 0 | 13 | 26 | 38 | 52 | 65 | 78 | 92 | 106 | 121 | 135 | 149 | 163 | 177 | 190 | 203 | 214 | 224 | 231 | 234 | 231 |
| Shadows −100 | 0 | 0 | 0 | 0 | 0 | 24 | 50 | 71 | 88 | 105 | 120 | 134 | 149 | 164 | 177 | 191 | 205 | 219 | 233 | 246 | 255 |
| Shadows −50 | 0 | 4 | 10 | 18 | 27 | 48 | 64 | 80 | 95 | 110 | 124 | 137 | 151 | 165 | 178 | 191 | 205 | 218 | 232 | 244 | 255 |

### Shadows + and Brilliance

Model: out = m + a(m) + k(m)·(in − m), all in codes; m is the local mean with σ ≈ 120 px. The
Brilliance residual falls from 12.3 without a local mean to 6.2 at σ 100 px and rises again to 7.4 at
200 px. Pairs k / a at local mean m:

| m | 8 | 40 | 72 | 104 | 136 | 168 | 200 | 232 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Shadows +50 | 1.26 / 3.8 | 1.23 / 11.0 | 1.18 / 15.3 | 1.03 / 11.0 | 0.95 / 4.7 | 0.96 / 1.8 | 1.00 / 0 | 1.00 / 0 |
| Shadows +100 | 1.94 / 12.4 | 1.88 / 35.9 | 1.69 / 53.7 | 1.16 / 40.3 | 0.82 / 17.4 | 0.85 / 6.3 | 1.00 / 0 | 1.00 / 0 |
| Brilliance −50 | 0.70 / −6.3 | 0.72 / −14.1 | 0.77 / −19.4 | 0.91 / −16.4 | 1.06 / −9.1 | 1.05 / 0.1 | 0.96 / 9.0 | 0.70 / 11.2 |
| Brilliance +50 | 1.31 / 3.4 | 1.29 / 10.7 | 1.25 / 18.0 | 1.12 / 18.3 | 0.93 / 11.5 | 0.94 / 0.8 | 1.09 / −10.4 | 1.50 / −12.8 |
| Brilliance +100 | 1.54 / 9.4 | 1.51 / 23.4 | 1.46 / 37.1 | 1.20 / 36.5 | 0.82 / 23.1 | 0.80 / 2.3 | 1.19 / −24.1 | 1.51 / −23.5 |

Brilliance −100 is close to the inverse of +100. Edge halo of Brilliance: at most 1.5 % of the
edge contrast.

## Colour sliders

![Saturation and Vibrance: factor per colour patch against its saturation; rings mark skin hues](measurements/colour.png)

The factor s_i of a patch is the least-squares factor in out − m = s_i·(in − m), with m the
mean of its linear R, G, B; "linear HSV saturation" is (max − min)/max of linear R, G, B.

| Slider | Median s_i | Range | Residual of the mix model | Mean grey out/in |
| --- | --- | --- | --- | --- |
| Saturation −100 | 0.000 | | max 0.50 | kept |
| Saturation −50 | 0.495 | | max 1.62 | kept |
| Saturation +50 | 1.22 | 1.00 to 2.11 | median 9.8, max 93 | 0.74 to 1.46 |
| Saturation +100 | 1.65 | 1.10 to 2.81 | median 32.2, max 109 | 0.74 to 1.80 |
| Vibrance −100 | 0.30 | 0.15 to 0.89 | median 0.7 | 0.99 to 1.02 |
| Vibrance −50 | 0.65 | 0.56 to 0.97 | median 0.8 | 0.99 to 1.01 |
| Vibrance +50 | 1.12 | 0.98 to 1.81 | median 2.2 | 0.98 to 1.01 |
| Vibrance +100 | 1.13 | 0.98 to 2.36 | median 2.1 | 0.98 to 1.01 |

- The grey of Saturation −100 is the plain mean of linear R, G and B (fitted weights 0.334,
  0.332, 0.334); luminance weights do not fit.
- Saturation + and Vibrance keep the hue in the linear mean-opponent plane within 1° on
  unclipped patches; measured in Oklab, CIELAB or Y'CbCr the hue moves by up to 9 to 13°.
- Vibrance +100 per colour: blue flower 2.36, foliage 1.86, light skin 1.17, dark skin 1.09,
  saturated colours 1.0.

![Warmth and Tint: Oklab shift per colour patch; the marked neutrals are chart patches one code off grey](measurements/warmth.png)

- Warmth +100 moves colours by Δa 0.014 to 0.066 and Δb 0.008 to 0.098; Tint +100 by Δa 0.023
  to 0.057 and Δb −0.040 to −0.005.
- Exact greys (R = G = B, the wedge) move by at most 0.0042. The chart neutrals "white" and
  "neutral 5" are one code off grey and already move by 0.010 to 0.015.
- Best fixed model, gains per channel in linear light: 4.7 to 12.9 steps mean. A 3×3 matrix,
  gains on encoded values, Bradford and a constant Oklab shift are no better.

## Spatial sliders

| Slider | Measured |
| --- | --- |
| Definition | gain on in − m flat over frequency, σ ≈ 170 px; small-signal gain 1.09, 1.21, 1.33, 1.45 at v 25, 50, 75, 100; the dark noise patch gets no gain |
| Sharpness | Gaussian σ 1.72 px; halo at large edges limited to about 0.4 of the contrast, no growth above v 50 |
| Noise Reduction | luma noise left at v 25, 50, 75, 100: ×0.29, 0.15, 0.10, 0.07 (σ 4) and ×0.57, 0.16, 0.12, 0.11 (σ 10); chroma ×0.16 at 25, ×0.06 at 100; lines with contrast 225 stay intact |

**Vignette**: r is the distance to the image centre divided by half the diagonal;
w = (1 − cos(π·t))/2 with t = (r − r0)/(r1 − r0) clipped to 0 to 1; the gain g multiplies linear
light.

| v | Form | Strength | r0 | r1 |
| --- | --- | --- | --- | --- |
| +50 | g = 1 − A·w | A 0.83 | 0.47 | 1.06 |
| +100 | g = 1 − A·w | A 0.955 | 0.46 | 1.00 |
| −50 | g = 2^(E·w) | E 2.2 | 0.63 | 1.16 |
| −100 | g = 2^(E·w) | E 2.5 | 0.62 | 1.12 |

## Order and working space

| Test | Max | Mean |
| --- | --- | --- |
| B01 against B02 (set order reversed) | 3.29 | 0.15 |
| B01 Exposure → Contrast / reverse | 0.71 / 21.4 | 0.21 / 8.28 |
| B03 Black Point → Exposure / reverse | 3.00 / 38.8 | 0.83 / 5.12 |
| B04 Brightness → Contrast / reverse | 1.24 / 11.5 | 0.33 / 5.58 |
| C02 (P3 copy) absolute gain, clip to P3 | 7.42 | 0.35 |
| A03 (sRGB) absolute gain, clip to P3 | 8.75 | 0.43 |
| P3 codes of C against sRGB codes of A (C01, C02, C03) | 131, 126, 44 | 4.93, 3.42, 1.58 |

## Filters

| Filter | Recipe |
| --- | --- |
| Vivid (Strahlend) | mid grey (code 128) to Y 0.34 instead of 0.21, black lifted to Oklab L 0.14, white Y 0.85; chroma ×1.33, 1.21, 1.06 for dark, mid, light; hue shifts −19° to +9°; skin chroma ×1.18 |
| Vivid Warm | Vivid tone, warm grey tint (Δa +0.03, Δb +0.02…0.03), cyan ×0.67, skin chroma ×1.28 |
| Vivid Cool | Vivid tone, cool tint (Δb −0.04…−0.016), cyan and blue ×1.2–1.4, skin chroma ×0.89 |
| Dramatic | mids kept, chroma ×0.69; orange and yellow ×1.0, blue and violet ×0.63–0.69 |
| Dramatic Warm | darker (code 128 to Y 0.16), warm tint, green ×0.49, hue shifts up to −35° |
| Dramatic Cool | Dramatic plus a cool tint (Δb −0.044 in the shadows), green towards cyan +17–20° |
| Mono (S/W Mittel) | 0.222 R + 0.707 G + 0.071 B in linear light, mild S-curve |
| Silvertone (Silbertöne) | 0.204 R + 0.744 G + 0.052 B in linear light, strong S-curve, shadows blue-green, highlights Δb +0.019 |
| Noir (S/W Dunkel) | about 0.25 R + 0.80 G − 0.05 B, steep contrast, no clean fit |

Recipe error over the whole cube, ΔE_ok×100 mean: tone curve, chroma gain and white balance
3.3 to 5.8; plus a 3×3 mixer 0.65 to 4.3; plus chroma and hue per 12 hue sectors 0.64 to 3.6.
The table method's own error on synthetic data: 0.05 to 0.17 mean. No filter has a local part:
residuals correlate with the neighbourhood at most 0.08.
