# Filters decision (M8)

Status 2026-12-01: **draft, user's pick: pending**. Thirteen looks and the body filter "Gym" run as
GLSL ES 3.0 shaders on the bench; the sheets for the pick are rendered. Names are working titles.

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Look shader | one point operation in linear light (`bench/filter/look.frag`), every look is a JSON file of parameters | 1.0 to 1.3 ms for 12 MP including the output pass; a look costs no code, only numbers |
| Parameters | channel mixer, tone curve on Oklab L (33 nodes), chroma gain by lightness, chroma and hue shift per 12 hue sectors, white balance, split toning, fade, grain, vignette, strength 0 to 100 | the model of the measured recipes (messreihe-belege.md, Filters) |
| Looks 1 to 4, 11, 12 | fitted to the measured iPhone tables | mean error 0.7 to 3.4 dE_ok x 100 |
| Looks 5 to 10 | fitted to CSS recipes (CSSgram values, MIT) | starting points only: the recipes are fan approximations |
| Look 13 | own recipe | no usable public recipe |
| Body filter Gym | seven stages, one slider s, no person mask | 30 ms for 12 MP, 26 ms of them the denoise |

## The looks

| No | Working name | Id | Origin | Error mean / p95 | GPU ms |
| --- | --- | --- | --- | --- | --- |
| 1 | Kräftig | `punch` | measured table, fitted | 3.40 / 7.92 | 1.3 |
| 2 | Kräftig warm | `punch-warm` | measured table, fitted | 2.57 / 5.82 | 1.3 |
| 3 | Kräftig kühl | `punch-cool` | measured table, fitted | 2.60 / 5.93 | 1.3 |
| 4 | Düster | `moody` | measured table, fitted | 1.13 / 2.38 | 1.3 |
| 5 | Warmer Film | `film-warm` | CSS recipe, grain added | 1.73 / 3.38 | 1.2 |
| 6 | Matt weich | `matte` | CSS recipe | 2.42 / 5.18 | 1.1 |
| 7 | Luftig hell | `airy` | CSS recipe | 2.28 / 4.59 | 1.2 |
| 8 | Retro-Tönung | `split-retro` | CSS recipe | 1.90 / 3.69 | 1.2 |
| 9 | Rosé | `rose` | CSS recipe, vignette by hand | 1.53 / 3.62 | 1.2 |
| 10 | Kontrast rau | `rough` | CSS recipe, vignette by hand | 3.93 / 7.38 | 1.2 |
| 11 | Schwarzweiß weich | `bw-soft` | measured table, fitted | 0.67 / 1.70 | 1.1 |
| 12 | Schwarzweiß hart | `bw-hard` | measured table, fitted | 2.06 / 6.73 | 1.0 |
| 13 | Kompaktkamera | `compact-cam` | own recipe | 2.46 / 4.99 | 1.2 |

The error is the distance to the target over all 35 937 nodes of the colour cube (dE_ok x 100, Oklab),
before the output pass fits colours into sRGB. For looks 5 to 10 and 13 the target is the recipe, not the
platform's real filter. Where the targets came from, all fit stages and the timing: [filters-messung.md](filters-messung.md).

## Body filter "Gym"

Name: **Gym** (working title; "Definition" is a slider of the Adjust tab). Seven stages behind one slider s from
0 to 100, each scaled linearly from neutral to the value at s = 100:

1. luma denoise (wavelet, threshold 0.5 of the noise level; the first version used 1.4 and made skin and beards waxy)
2. deeper shadows, at most 8 codes in the lower mids and 1 at the black end, none at the top
3. edge-aware local contrast on luma, at most 17 %
4. fine luma sharpening (sigma 1 px at 4032 px, threshold 2 codes, halo limit 8 codes)
5. skin: hue stays on the skin line (52 degrees), skin 5 % darker, chroma +15 % (the shadows lose chroma; this
   keeps skin neither greyer nor oranger), and 30 % of the detail of stages 3 and 4 is taken back on skin, a
   further 40 % on strongly coloured skin and in very bright areas (face, flushed or sunburnt skin, highlights)
6. split toning, cool shadows and warm highlights, small; skin keeps its hue even when it is dark
7. light vignette

It uses the guide of the local sliders and runs without a person mask. Effect on 9 photos (8 public, 1 own
photo of the user) at 1600 px, mean over the photos, before and after the tuning of 2026-12-01:

| Measure | Gym 50 before / after | Gym 100 before / after |
| --- | --- | --- |
| Skin hue shift (degrees) | -0.25 / -0.03 | -0.78 / -0.10 |
| Skin chroma (ratio) | 0.96 / 1.04 | 0.92 / 1.06 |
| Skin texture (ratio of local contrast) | 0.83 / 0.93 | 0.74 / 0.86 |
| Noise gain in flat areas (ratio) | 0.62 / 0.86 | 0.40 / 0.74 |
| Halo of stages 3 and 4, 99th percentile (codes) | 0.5 / 0.6 | 0.8 / 1.5 |
| Extra pixels below code 8 (percentage points) | 0.7 / 0.4 | 1.8 / 1.0 |

The halo before is lower only because the strong denoise smoothed the edges; the sheets show no halos after.
Method and the stage by stage numbers: [filters-messung.md](filters-messung.md).

## Open

- **User's pick: pending.** The sheets are in `~/Bilder/fructus-filter/blaetter/` (outside the repository);
  the decision is made on them, in the user's words: number and name.
- Names and number of looks are open (plan item O7); all names are working titles and none is a platform name.
- The fit to the CSS recipes shows how well the model holds a recipe, not how close the look is to a platform.
- Looks 8 and 10 push light backgrounds to yellow or green tints on the sheets; their recipes may need a hand
  edit once the pick is made.
- The body filter's skin line (52 degrees), the amounts and the stage order are INFERRED from the research and
  tuned by eye on 8 public photos and an own photo of the user; they need more own photos in other light. Without
  a mask the vignette and the local contrast act on the background too, and the skin rule also catches hair and
  wood of the same hue.
- The shader runs only with Mesa on an RX 6800 XT; the phone's GPU time and the half-float result are not
  tested. The denoise is the cost (26 ms); on a phone it may need the preview size.
