# Filters: fit, targets and timing (M8)

Evidence for [filters.md](filters.md). Tool: `bench/filter_ab.py`; shader and parameters: `bench/filter/`.
Machine: AMD RX 6800 XT on Mesa, 2026-12-01.

## Model

`look.frag` runs on the linear image of the app's linearize pass and returns linear light for the output
pass, so it can move into `core/render` unchanged. Order: 3 x 3 channel mixer, Oklab, tone curve on L
(33 nodes, linear between), chroma gain by lightness (L = 0, 0.5, 1) times a gain per hue sector (12 sectors
centred on 30 degrees times i, linear between), hue shift per sector, offsets of (a, b) for white balance and
for the shadows and highlights (weights (1 - L)^2 and L^2), grain on L, fade to a colour, the cosine
vignette of the vignette decision, then the blend with the unfiltered pixel by strength / 100.

## Targets and starting values

| Looks | Target | Start |
| --- | --- | --- |
| 1, 2, 3, 4 | the 33 x 33 x 33 tables D01 to D04 of the iPhone series (local, not in the repository) | the grey diagonal of the table gives the tone curve; recipes in messreihe-belege.md, Filters |
| 11, 12 | tables D07 and D09 | channel mix 0.222 / 0.707 / 0.071 and 0.25 / 0.80 / -0.05, equal rows, no chroma |
| 5 to 10 | the recipe evaluated on the node grid by `css.py` | CSSgram values (MIT, `bench/filter/CSSGRAM-LICENSE.md`) in `css_recipes.json` |
| 13 | its own recipe in `css_recipes.json` | contrast 1.12, saturation 1.2, brightness 1.06, cool overlay, light vignette and grain |

Only fitted parameters stay in the repository: the look files hold the parameters and the error, never a
table value. CSS recipes run on sRGB codes: first the layers in file order, then the filter functions
(the browser applies a filter to the element with its overlays; this order is an assumption). Gradients are
no point operations: the vignette part of looks 9 and 10 is worked out by hand from the gradient stops
(corner gain 0.65 and 0.67 in codes, 0.6 and 0.58 as strength of the cosine ramp in linear light) and is
centred, not placed at 40 % as in the recipe.

## Fit

Levenberg-Marquardt on the shader itself (finite differences, 1 ms per evaluation), six stages: tone,
chroma by lightness and white balance; sector chroma; sector hue and split toning; the mixer; all together.
Error in dE_ok x 100 over the whole cube:

| Look | After tone, chroma, balance | After all | p95 | max |
| --- | --- | --- | --- | --- |
| 1 `punch` | 5.10 | 3.40 | 7.92 | 17.40 |
| 2 `punch-warm` | | 2.57 | 5.82 | 11.57 |
| 3 `punch-cool` | | 2.60 | 5.93 | 10.76 |
| 4 `moody` | | 1.13 | 2.38 | 3.89 |
| 11 `bw-soft` | | 0.67 | 1.70 | 5.46 |
| 12 `bw-hard` | | 2.06 | 6.73 | 11.91 |

- The identity look is 6.66 off table D01. The documented recipe error of messreihe-belege.md (0.64 to 3.6
  with sectors) is met; `punch` is the worst of the iPhone looks at 3.40.
- Where the error sits (`punch`): the lightness of saturated colours at mid tones (mean 3.0 to 4.0 in L x 100
  for input L 0.35 to 0.7), not the grey axis. A tone curve per Oklab L, per luminance ratio or per channel
  gave 5.5, 5.3 and 5.0 on tone alone, so the domain is not the cause; the filter's lightness depends on hue and
  chroma more than the 12 sectors express. A sector gain on L would be the next parameter.
- The tables carry the P3 container and the 4:2:0 chroma of the exports (ASSUMED to explain part of the error at saturated corners); the table method's own error is 0.05 to 0.17 mean on synthetic data (messreihe-belege.md).

## Timing

`python3 bench/filter_ab.py time`: 12 MP (4000 x 3000), median of nine runs, look pass plus output pass,
without the linearize pass that every render shares.

| Pass | GPU ms |
| --- | --- |
| each of the 13 looks | 2.2 to 2.6 |
| body filter, all stages | 30.6 |
| of which denoise (wavelet, 5 levels) | 25.2 |
| local tone: guide and apply | 4.1 |
| sharpening (4 passes) | 6.3 |
| skin, toning, vignette and output pass | 2.1 |

The stage rows are single-stage runs and do not add up to the total. The sharpening and the local tone use the
candidate shaders of M3 unchanged (`bench/kandidaten/`).

## Sheets and photos

`python3 bench/filter_ab.py sheet`: per photo one sheet with the original, the 13 looks at strength 100 and
the body filter at 50 and 100; for portraits and gym photos also a 1:1 crop of the body filter at 25, 50 and
100. Eleven public photos (CC0, public domain, CC BY, CC BY-SA) in `~/Bilder/fructus-filter/bilder/` with
`LICENCES.md`; sheets in `~/Bilder/fructus-filter/blaetter/`. None of it is in the repository.
