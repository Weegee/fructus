# Filters decision (M8)

Status 2026-12-01: **draft, user's pick: pending**. Thirteen looks and the body filter "Definition" run as
GLSL ES 3.0 shaders on the bench; the sheets for the pick are rendered. Names are working titles.

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Look shader | one point operation in linear light (`bench/filter/look.frag`), every look is a JSON file of parameters | 2.2 to 2.6 ms for 12 MP including the output pass; a look costs no code, only numbers |
| Parameters | channel mixer, tone curve on Oklab L (33 nodes), chroma gain by lightness, chroma and hue shift per 12 hue sectors, white balance, split toning, fade, grain, vignette, strength 0 to 100 | the model of the measured recipes (messreihe-belege.md, Filters) |
| Looks 1 to 4, 11, 12 | fitted to the measured iPhone tables | mean error 0.7 to 3.4 dE_ok x 100 |
| Looks 5 to 10 | fitted to CSS recipes (CSSgram values, MIT) | starting points only: the recipes are fan approximations |
| Look 13 | own recipe | no usable public recipe |
| Body filter | seven stages, one slider s, no person mask | 31 ms for 12 MP, 25 ms of them the denoise |

## The looks

| No | Working name | Id | Origin | Error mean / p95 | GPU ms |
| --- | --- | --- | --- | --- | --- |
| 1 | Kräftig | `punch` | measured table, fitted | 3.40 / 7.92 | 2.3 |
| 2 | Kräftig warm | `punch-warm` | measured table, fitted | 2.57 / 5.82 | 2.2 |
| 3 | Kräftig kühl | `punch-cool` | measured table, fitted | 2.60 / 5.93 | 2.2 |
| 4 | Düster | `moody` | measured table, fitted | 1.13 / 2.38 | 2.3 |
| 5 | Warmer Film | `film-warm` | CSS recipe, grain added | 1.73 / 3.38 | 2.5 |
| 6 | Matt weich | `matte` | CSS recipe | 2.42 / 5.18 | 2.3 |
| 7 | Luftig hell | `airy` | CSS recipe | 2.28 / 4.59 | 2.2 |
| 8 | Retro-Tönung | `split-retro` | CSS recipe | 1.90 / 3.69 | 2.4 |
| 9 | Rosé | `rose` | CSS recipe, vignette by hand | 1.53 / 3.62 | 2.5 |
| 10 | Kontrast rau | `rough` | CSS recipe, vignette by hand | 3.93 / 7.38 | 2.5 |
| 11 | Schwarzweiß weich | `bw-soft` | measured table, fitted | 0.67 / 1.70 | 2.2 |
| 12 | Schwarzweiß hart | `bw-hard` | measured table, fitted | 2.06 / 6.73 | 2.3 |
| 13 | Kompaktkamera | `compact-cam` | own recipe | 2.46 / 4.99 | 2.6 |

The error is the distance to the target over all 35 937 nodes of the colour cube (dE_ok x 100, Oklab),
before the output pass fits colours into sRGB. For looks 5 to 10 and 13 the target is the recipe, not the
platform's real filter. Where the targets came from, all fit stages and the timing: [filters-messung.md](filters-messung.md).

## Body filter "Definition"

Seven stages behind one slider s from 0 to 100, each scaled linearly from neutral to the value at s = 100:
luma denoise, deeper shadows (up to 15 codes in the lower mids, none at the top), edge-aware local contrast
on luma (up to 20 %), fine luma sharpening (sigma 1 px at 4032 px, threshold 2 codes), skin protection on
the hue line of 52 degrees (hue stays, skin gets 5 % darker, chroma +5 %), split toning (cool shadows, warm
highlights), a light vignette. It needs the guide of the local sliders and runs without a person mask.

## Open

- **User's pick: pending.** The sheets are in `~/Bilder/fructus-filter/blaetter/` (outside the repository);
  the decision is made on them, in the user's words: number and name.
- Names and number of looks are open (plan item O7); all names are working titles and none is a platform name.
- The fit to the CSS recipes shows how well the model holds a recipe, not how close the look is to a platform.
- Looks 8 and 10 push light backgrounds to yellow or green tints on the sheets; their recipes may need a hand
  edit once the pick is made.
- The body filter's skin line (52 degrees), the amounts and the stage order are INFERRED from the research
  and first guesses: only one 1:1 crop was looked at. They need the owner's own photos. Without a mask the vignette and the
  local contrast act on the background too.
- The shader runs only with Mesa on an RX 6800 XT; the phone's GPU time and the half-float result are not
  tested. The denoise is the cost (25 ms); on a phone it may need the preview size.
