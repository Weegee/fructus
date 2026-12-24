# Filters decision (M8)

Status 2026-12-01: **accepted, names final; the strip is built as variant A** (one row of looks, the strength
slider fixed below; picked by the user, see `docs/development/views/filter/`). All thirteen looks and the
body filter Athletic are accepted, the final tuning of Athletic (49b5a4c) too; Athletic got a new form on
2026-12-23 (below). The filters run as step 10 of the
render chain in `core/render`, on the bench and on the phone: [rendering.md](../rendering.md).

## Result

| Part | Choice | Why |
| --- | --- | --- |
| Look shader | one point operation in linear light (`shader/look.frag`), every look is a JSON file of parameters in `shader/looks/` | about 1 ms for 12 MP; a look costs no code, only numbers |
| Parameters | channel mixer, tone curve on Oklab L (33 nodes), chroma gain by lightness, chroma and hue shift per 12 hue sectors, white balance, split toning, fade, grain, vignette, strength 0 to 100 | the model of the measured tables and of the recipes |
| Looks strong, sunny, cold, moody, classic, dark | fitted to the measured iPhone tables | mean error 0.7 to 3.4 dE_ok x 100 |
| Looks analog, matte, airy, rosy, gritty, nostalgic | fitted to CSS recipes (CSSgram values, MIT) | starting points only: the recipes are fan approximations |
| Look retro | own recipe | no usable public recipe |
| Body filter Athletic | sliders computed for each photo, then denoise, local contrast and sharpening; one strength, no person mask | the version picked blind on 2026-12-23; about 30 ms for 12 MP on the bench GPU, most of it the denoise |

## Names

English only, one-word adjectives, identical in every language (`translatable="false"` in `values/strings.xml`,
no German entries); the texts around them are translated. No name is a platform name. The order is the order of
the strip, "None" comes first.

| No | Name | Key | Old id | Origin | Error mean / p95 |
| --- | --- | --- | --- | --- | --- |
| 1 | Athletic | `athletic` | Gym | body filter | - |
| 2 | Bright | `bright` | - | method C of Auto | - |
| 3 | Strong | `strong` | `punch` | measured table, fitted | 3.40 / 7.92 |
| 4 | Sunny | `sunny` | `punch-warm` | measured table, fitted | 2.57 / 5.82 |
| 5 | Cold | `cold` | `punch-cool` | measured table, fitted | 2.60 / 5.93 |
| 6 | Moody | `moody` | `moody` | measured table, fitted | 1.13 / 2.38 |
| 7 | Analog | `analog` | `film-warm` | CSS recipe, grain added | 1.73 / 3.38 |
| 8 | Matte | `matte` | `matte` | CSS recipe | 2.42 / 5.18 |
| 9 | Airy | `airy` | `airy` | CSS recipe | 2.28 / 4.59 |
| 10 | Rosy | `rosy` | `rose` | CSS recipe, vignette by hand | 1.53 / 3.62 |
| 11 | Gritty | `gritty` | `rough` | CSS recipe, vignette by hand | 3.93 / 7.38 |
| 12 | Nostalgic | `nostalgic` | `split-retro` | CSS recipe | 1.90 / 3.69 |
| 13 | Retro | `retro` | `compact-cam` | own recipe | 2.46 / 4.99 |
| 14 | Classic | `classic` | `bw-soft` | measured table, fitted | 0.67 / 1.70 |
| 15 | Dark | `dark` | `bw-hard` | measured table, fitted | 2.06 / 6.73 |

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

## Athletic with sliders for each photo (2026-12-23)

The fixed recipe (next section) was compared blind with a version that sets the sliders for each photo, on 15 photos
of the owner with a wish picture each, two versions at a time:

| Duel on 15 photos | New preferred | Other preferred | p (one-sided sign test) |
| --- | --- | --- | --- |
| New against the fixed recipe | 11 | 4 | 0.059 |
| New against the original | 13 | 2 | 0.004 |

The lead over the fixed recipe is not significant on its own; the lead over the original is. The owner picked the new
version.

| Mean CIEDE2000 to the wish picture, 512 px | Distance |
| --- | --- |
| Original | 6.42 |
| Fixed recipe at strength 100 | 6.97 |
| New, each photo predicted from the other 14 (the version judged) | 3.39 |
| New as shipped, on the 15 photos it was fitted to | 2.92 |

The last number is no measure of how well it does on a new photo.

What it does:

- The block `model` of `looks/athletic.json` is a ridge model (lambda 10) per slider on L* at the percentiles 25, 50
  and 75 and the means of a* and b* of the measure image, held to the range of the values it was fitted to. It runs by
  the rules of Auto, with the same highlight limit. No gain factor.
- The values depend only on the photo. They are measured once per open photo, when first needed.
- Until 0.5 each slider of the render was the person's value plus `floor(value x strength / 100 + 0.5)`, held to the range of the
  slider, Auto's included; since 0.6.0 the filter takes the place of Auto (next section).
- Of the fixed recipe, stages 1, 3 and 4 stay (denoise, local contrast, sharpening with less of it on skin). Deeper
  shadows, the skin rule, chroma, split toning and vignette are off (neutral values in `params`).
- Edits saved with Athletic get the new form.
- `bench/filter_ab.py render --gym` and its Gym sheets still run the fixed recipe (`GymParams`). The app's form is
  `Renderer.with_filter_values` in `bench/fructus_render.py`.

## Bright, and computing filters in the place of Auto (2026-12-24)

Bright was a style of Auto (method C, [auto.md](auto.md)). The owner's order: Auto uses Rich alone, Bright becomes a
filter that computes like Athletic. At strength 100 on a photo without edits it gives what the style gave: the block
`model` of `looks/bright.json` is the block `c` of `auto.json`, and tests on both sides compare them.

Auto and a computing filter both answer "which light and colour does this photo need", so adding them corrected twice.
Each slider now knows two parts, the one Auto set and the one set by hand. With a computing filter at strength s the
render uses

`hand + (auto - scaled(auto, s)) + scaled(filter, s)`

so at 100 the filter replaces Auto, at 0 Auto is untouched, and between them one fades into the other. The sliders show
the hand part while such a filter is on. The name of the filter stands under Auto, and a tap on Auto
changes nothing, says why and offers to take the filter off. The looks do not compute, so
they still lie on top of Auto.

Weighed and not taken: setting Auto's sliders to 0 when the filter is tapped (taking the filter off would not bring them
back), and measuring the photo with Auto's values for the filter (its model was fitted to photos without edits).
Drafts of older versions do not know the two parts: their values count as set by hand.

## Fixed recipe of Athletic (working name Gym)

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
- Athletic's sliders are fitted to 15 photos; how they do on other skin, other light and other kinds of photo is
  not measured. Without a mask its local contrast acts on the background too.
- The reference images of the looks and of Athletic, its new form included (run again on 2026-12-23), agree between
  Mesa and the phone's GPU (Mali-G715, 129 renders,
  largest difference 1 step in 8 bits, 12 half-float steps in the linear image).
