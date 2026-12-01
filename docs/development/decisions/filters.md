# Filters decision (M8)

Status 2026-12-01: **accepted, names final; the strip is built as variant A** (one row of looks, the strength
slider fixed below; picked by the user, see `docs/development/views/filter/`). All thirteen looks and the
body filter Athletic are accepted, the final tuning of Athletic (49b5a4c) too. The filters run as step 10 of the
render chain in `core/render`, on the bench and on the phone: [rendering.md](../rendering.md).

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Look shader | one point operation in linear light (`shader/look.frag`), every look is a JSON file of parameters in `shader/looks/` | about 1 ms for 12 MP; a look costs no code, only numbers |
| Parameters | channel mixer, tone curve on Oklab L (33 nodes), chroma gain by lightness, chroma and hue shift per 12 hue sectors, white balance, split toning, fade, grain, vignette, strength 0 to 100 | the model of the measured tables and of the recipes |
| Looks strong, sunny, cold, moody, classic, dark | fitted to the measured iPhone tables | mean error 0.7 to 3.4 dE_ok x 100 |
| Looks analog, matte, airy, rosy, gritty, nostalgic | fitted to CSS recipes (CSSgram values, MIT) | starting points only: the recipes are fan approximations |
| Look retro | own recipe | no usable public recipe |
| Body filter Athletic | seven stages, one strength, no person mask, built from the chain's own shaders | about 30 ms for 12 MP on the bench GPU, most of it the denoise |

## Names

English only, one-word adjectives, identical in every language (`translatable="false"` in `values/strings.xml`,
no German entries); the texts around them are translated. No name is a platform name. The order is the order of
the strip, "None" comes first.

| No | Name | Key | Old id | Origin | Error mean / p95 |
| --- | --- | --- | --- | --- | --- |
| 1 | Athletic | `athletic` | Gym | body filter | - |
| 2 | Strong | `strong` | `punch` | measured table, fitted | 3.40 / 7.92 |
| 3 | Sunny | `sunny` | `punch-warm` | measured table, fitted | 2.57 / 5.82 |
| 4 | Cold | `cold` | `punch-cool` | measured table, fitted | 2.60 / 5.93 |
| 5 | Moody | `moody` | `moody` | measured table, fitted | 1.13 / 2.38 |
| 6 | Analog | `analog` | `film-warm` | CSS recipe, grain added | 1.73 / 3.38 |
| 7 | Matte | `matte` | `matte` | CSS recipe | 2.42 / 5.18 |
| 8 | Airy | `airy` | `airy` | CSS recipe | 2.28 / 4.59 |
| 9 | Rosy | `rosy` | `rose` | CSS recipe, vignette by hand | 1.53 / 3.62 |
| 10 | Gritty | `gritty` | `rough` | CSS recipe, vignette by hand | 3.93 / 7.38 |
| 11 | Nostalgic | `nostalgic` | `split-retro` | CSS recipe | 1.90 / 3.69 |
| 12 | Retro | `retro` | `compact-cam` | own recipe | 2.46 / 4.99 |
| 13 | Classic | `classic` | `bw-soft` | measured table, fitted | 0.67 / 1.70 |
| 14 | Dark | `dark` | `bw-hard` | measured table, fitted | 2.06 / 6.73 |

The error is the distance to the target over all 35 937 nodes of the colour cube (dE_ok x 100, Oklab),
before the output pass fits colours into sRGB. For the CSS and own recipes the target is the recipe, not the
platform's real filter. Where the targets came from, all fit stages and the timing: [filters-measurement.md](filters-measurement.md)
(it still uses the old ids).

## Place in the chain

Step 10, after the colour sliders and before Definition and the geometry; the reasons and the passes are in
[rendering.md](../rendering.md). Athletic is built from the chain's shaders (`noise_*` copies, `local.frag`
with its own guide `guide_gym`, `sharpen_*` with a new `u_threshold`, `gym_finish.frag`). One change against the
tuned bench version: its local contrast ran on the luma alone (`mod_apply.frag`); the chain's `local.frag` keeps
the colours by a ratio. The result differs by a mean of 0.1 code (99.9th percentile 1, single pixels up to 13).
The looks match the old bench pipeline bit for bit.

## Body filter Athletic (working name Gym)

Key `athletic`. The numbers below use the working name Gym. Seven stages behind one strength s from
0 to 100, each scaled linearly from neutral to the value at s = 100:

1. luma denoise (wavelet, threshold 0.5 of the noise level; the first version used 1.4 and made skin and beards waxy)
2. deeper shadows, at most 8 codes in the lower mids and 1 at the black end, none at the top
3. edge-aware local contrast on luma at mid frequencies (guide scale 5 % of the long edge), up to 34 % in the
   mids (first version: scale 3 %, at most 17 %)
4. fine luma sharpening (sigma 1 px at 4032 px, threshold 2 codes, halo limit 8 codes)
5. skin: the window is wide (Oklab hue 32 degrees, full within 22, zero at 46) because pale or flushed skin under cool
   light can sit at a hue of 10 to 25, not on the textbook line. Hue is pulled towards 40 degrees by at most 16 degrees,
   in proportion to its distance below 40 (starts 8 degrees below it, full at 24; skin, hair and tans at or above it
   stay put) and never above 46; chroma +37 % on lit skin but only +15 % on dark skin, hair and beards (blended between
   lightness 0.45 and 0.60), skin 5 % lighter; 30 % of the sharpening is taken back on skin, a further 40 % on strongly coloured
   skin and in very bright areas (face, flushed skin, highlights), but only a fifth of that share of the local
   contrast, so the definition of arms and shoulders stays
6. split toning, cool shadows and warm highlights (highlight offsets 0.006 and 0.015 in a and b), small; the cool tint is off on skin (it took a third of the
   chroma of pale skin and turned it grey)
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
Method and the stage by stage numbers: [filters-measurement.md](filters-measurement.md).

Second tuning, 2026-12-01, on an own photo of the user only, 1600 px, mean over the skin pixels (skin = Oklab hue
-12 to 30 degrees, chroma 0.015 to 0.10 in the input). The earlier skin rule missed this photo's skin altogether
(hue 13 degrees against a window at 52 +- 28), so its protection and its darkening did nothing and only the warm
highlight tint moved it. Method and sources: [filters-measurement.md](filters-measurement.md).

| Measure | Gym 50 old / new | Gym 100 old / new |
| --- | --- | --- |
| Skin hue shift (degrees, Oklab) | +2.5 / +4.1 | +4.4 / +8.0 |
| Skin colour change in CIELAB (da*, db*) | +0.4, +0.6 / +0.7, +1.1 | +0.8, +1.1 / +1.2, +2.2 |
| Skin chroma (ratio) | 1.06 / 1.09 | 1.11 / 1.19 |
| Skin lightness (dL*) | -1.1 / -1.3 | -2.2 / -2.6 |
| Local contrast on skin, 3 % scale (ratio) | 1.03 / 1.05 | 1.06 / 1.10 |
| Skin texture (ratio of local deviation) | 0.94 / 0.96 | 0.88 / 0.92 |
| Halo, 99th percentile of the overshoot (Oklab L x 255) | 20.6 / 21.0 | 24.5 / 26.4 |
| Pixels at code 254 or more (percentage points) | -0.15 / -0.13 | -0.15 / -0.14 |
| Pixels below code 8 (percentage points) | +0.28 / +0.49 | +0.07 / +0.54 |

The warm shift at Gym 100 is a plausible size: the studies behind it chose changes of about +1 to +5 in b* for a
healthier look, and a face colour change is noticed from about 1.5 in dE*ab. The halo measure of this run is on
another scale than the table above (Oklab L instead of luma codes) and is only good for old against new. The
sheets (whole picture and 200 % crops of several body parts, face and a body edge against the background) show no
halos, no crunchy hair and no plastic skin at Gym 100.

Third tuning, 2026-12-01, same photo, same measure and mask as the second (1600 px, mean over the skin pixels), after
the user found the skin could be a little warmer and healthier and was otherwise content. Only the skin pull, the skin
chroma and lightness and the warm highlight tint changed; the other stages did not. Old is the state before this
tuning, measured again with this mask.

| Measure | Gym 50 old / new | Gym 100 old / new |
| --- | --- | --- |
| Skin colour change in CIELAB (da*, db*) | +0.6, +1.0 / +1.2, +1.9 | +1.1, +2.0 / +2.1, +4.1 |
| Skin lightness (dL*) | -1.5 / +0.2 | -2.9 / +0.3 |
| Skin colour change (dE*ab) | 1.9 / 2.2 | 3.7 / 4.6 |
| Skin hue shift (degrees, Oklab) | +4.0 / +6.9 | +7.8 / +13.4 |
| Skin chroma (ratio) | 1.09 / 1.18 | 1.18 / 1.36 |
| Beard hue (degrees, Oklab; 41.7 in the photo) | +0.1 / 0.0 | +0.3 / 0.0 |
| Beard chroma (ratio) | 1.04 / 1.06 | 1.07 / 1.11 |
| Hair and beard hue shift (degrees, dark warm pixels) | +1.6 / +1.6 | +2.9 / +2.9 |

At Gym 100 the shift is inside the range of the studies (+1.6 to +2.4 in a*, +1.3 to +5.3 in b*, about +1 in L*) and no
skin pixel crosses the hue limit of 46 degrees. The hue pull of the old rule also moved hair, so the pull now starts
8 degrees below the target instead of 0, and the extra chroma is blended out below lightness 0.45 to 0.60: hair and
beard hue stay where they were. The sheets show a faint rosy cast on the cheeks at Gym 100, no orange skin and no
change in the beard colour.

## Open

- **UI variant:** A is built. A second round after a day of use may change it.
- The fit to the CSS recipes shows how well the model holds a recipe, not how close the look is to a platform.
- Gritty and nostalgic push light backgrounds to yellow or green tints on the sheets; their recipes may need a
  hand edit after use.
- The body filter's skin window (centre 32 degrees), the warm target (40) and limit (46), the amounts and the stage
  order are INFERRED from the research and tuned by eye on public photos and an own photo of the user. Other skin
  (dark, tanned, other light) needs own photos in other light. Without a mask the vignette and the local contrast
  act on the background too, and the skin rule also catches hair and wood of the same hue.
- The reference images of the looks and of Athletic agree between Mesa and the phone's GPU (Mali-G715, 129 renders,
  largest difference 1 step in 8 bits, 12 half-float steps in the linear image).
