# Auto decision

Status 2026-12-24: from 0.6.0 Auto is **method rich** alone, and method C lives on as the filter **Bright**
([filters.md](filters.md)). The owner's reason: with Bright as a filter that computes per photo like Athletic, Auto needs
neither two styles nor a setting. The sections below tell how both came about.

0.3.0 shipped **method C** (Bright) alone. In the first blind comparison it beat method A but missed the
rule set beforehand; the owner chose to release it all the same. 0.4.0 added Rich after
it had won a blind comparison. `"method": "a"` in `auto.json` brings method A back.

Pick: rich

Method C multiplies one recipe of slider values by two strengths per photo: one for the light sliders, read from the
L* percentiles 25, 50 and 75 of the measure image, and one for Saturation and Vibrance, read from its median L* and
its mean chroma. Warmth and Tint are fixed, Exposure goes to 0. Every value lands on its slider and stays adjustable.

## Two styles (0.4.0 to 0.5.1)

The owner picked on 2026-12-22 to offer two looks, chosen in the menu on a long press of Auto or on the settings
page behind the gear (variant B of three rendered ones). **Bright** is block `c` of `auto.json`, **Rich** is block
`rich`; Rich is preset.
A tap sets the sliders of both styles; that has stayed, so a second Auto gives the same values whatever light and colour
held before. A stored choice of the style is ignored since 0.6.0.

## Rich

Rich has no recipe with two strengths but a linear model per slider on the L* percentiles 25, 50 and 75, each held to
the range of the values it was fitted to. It was fitted on 2026-12-22 to the owner's own edits of 24 photos (ridge,
standardised features, λ = 20); per photo the closest slider values were searched first, with a cost of 0.01 per unit so
that values which cancel each other out stay small. The photos and edits are private and not in the repository.

Mean CIEDE2000 at 384 px to the owner's edits; smaller is closer.

| Version | Distance | Kind of number |
| --- | --- | --- |
| unedited | 3.34 | |
| Bright | 3.48 | fitted to other pictures |
| Rich, first form | 2.74 | leave-one-out, 20 of 24 photos closer than unedited, one at worst 1.3 further away |
| **Rich, now** | **2.63** | leave-one-out, 18 of 24 closer, one at worst 2.7 further away |
| best slider values per photo | 1.05 | searched with the edit in view |

A recipe with two strengths as in C stayed at 3.10 (unedited 3.36, both at 512 px).

The first form hardly changed the photos (second blind comparison, below). Three things changed after it:

- The weights and intercepts are multiplied by 1.5. A ridge fit pulls towards small values.
- `protect` allows 3 % more clipped pixels and sets no P99 limit; before 1 % and 0.98. The owner's edits add up to 4 %.
- `lightFirst`: in the first four rounds the limit takes back only Exposure, Highlights, Shadows and Contrast. Before,
  a few bright pixels took the colours back too.

The median change of a photo is now 2.8 (CIEDE2000, 384 px), against 3.1 for the owner's edits (512 px). All these
numbers were chosen on the same 24 photos; a blind comparison has to confirm Rich.

## Second blind comparison: the rule

Set on 2026-12-22, before any result. The same 24 photos; each sheet shows the original, the iPhone result, Bright and
Rich in random order. Rich is computed per photo by a model fitted without that photo. Questions as in the first one.

Rich wins, and is released as the preset, when all three hold:

- Rich is a favourite at least as often as the original.
- Rich is a favourite more often than Bright.
- At most 2 results of Rich are too bright.

Otherwise Rich is not released in this form. The owner has seen these photos before, in the first comparison and while
editing them, which the random order does not undo.

Result, 2026-12-22, all 48 questions answered (several favourites per sheet were allowed):

| Version | Favourite | Too bright |
| --- | --- | --- |
| Bright | 8 | 0 |
| iPhone | 7 | 1 |
| original | 6 | 0 |
| Rich | 4 | 0 |
| none | 4 | |

Rich does not win: it is a favourite less often than the original and than Bright. It is not released in this form.
No result was too bright. The counts are small, and between the two comparisons the original went from 10 to 6 and
Bright from 6 to 8 on the same photos, so differences of a few sheets say little.

The owner added that many versions differed only in nuances and that they decided by gut feeling within 5 to 10 seconds.
Measured at 512 px, the median CIEDE2000 to the original is 1.1 for Rich, 2.5 for Bright, 3.1 for the owner's own edits
and 3.5 for the iPhone. This Rich hardly changes the photo, so the comparison rejects its strength, not its direction.

## Third blind comparison: the target itself

Set on 2026-12-22, before any result. The original against the owner's own edit of the same 24 photos, in random order,
with "no difference" as a third answer. The own edits win when a one-sided sign test over the sheets with a preference
gives p < 0.05 (17 of 24, 14 of 19). Then a stronger Rich is worth fitting; otherwise the target does not carry it.

Result, 2026-12-22: the own edit was better on 18 sheets, the original on 1, no difference on 5 (p < 0.0001). The
owner's taste carries as the target; what failed is how far Rich follows it. Rich is fitted again, stronger.

## Fourth blind comparison: the stronger Rich

Set on 2026-12-22, before any result: original, Bright and the stronger Rich, computed per photo without that photo.
The rule is the one of the second comparison. Until it is met, Rich stays on its branch.

Result, 2026-12-23, all 48 questions answered (several favourites per sheet were allowed):

| Version | Favourite | Too bright |
| --- | --- | --- |
| Rich | 15 | 1 |
| Bright | 10 | 0 |
| original | 6 | 0 |
| none | 2 | |

Rich wins: all three conditions hold, so it is released as the preset. The owner had seen these 24 photos in the
earlier comparisons, and Rich learned from the owner's edits of the other 23; photos from other sources are untested.

## Later blind comparisons: duels only

Since 2026-12-23, at the owner's wish, a blind comparison shows two versions at a time, with "no difference" as the
third answer. `bench/auto_ab.py` writes and scores such duels. The comparisons above showed three or four versions per
sheet; their results stand.

## Distance to the iPhone result

Mean CIEDE2000 at 512 px on the 33 training pairs without a hand edit, measured on 2026-12-22; smaller is closer.

| Version | Distance | Kind of number |
| --- | --- | --- |
| unedited | 3.75 | |
| A as shipped in 20261216.01 | 5.85 | |
| A with refitted constants | 2.33 | fitted on the same pictures |
| fixed recipe | 1.97 | 5-fold cross-validated |
| **C** | **1.80** | 5-fold cross-validated |
| C after the highlight limit | 1.76 | fitted on the same pictures |

A darkens photos the iPhone brightens: it moves the median to middle grey in both directions, sets no Brightness
and raises the colours too little. C is weakest on sunsets; three training pictures are too few for a rule of their own.

## Blind comparison: the rule

Set on 2026-12-22, before any result. 24 sheets with new pictures; each shows the original, the iPhone result, A and C
in random order. Per sheet the owner names the favourites (several on a tie, or none) and every picture that is too bright.

C wins when all three hold:

- C is a favourite on at least 7 of the 24 sheets.
- C is a favourite at least as often as the iPhone result.
- At most 2 results of C are too bright.

If only the first and the third hold, C beats A but not the iPhone, and the owner decides. Otherwise there is no
release. The commands are in [auto-measurements.md](../auto-measurements.md).

## Blind comparison: the result

2026-12-22, 24 sheets; several favourites per sheet were allowed.

| Version | Favourite | Too bright |
| --- | --- | --- |
| original | 10 | 0 |
| iPhone result | 7 | 4 |
| C | 6 | 2 |
| A | 0 | 1 |
| none | 6 | |

C missed the first condition by one sheet and the second as well; the third holds. By the rule that meant no release.
The owner overruled it, as A was never a favourite. The untouched photo won most often: the next version of Auto has
to hold back more.

## Blind check of 2026-12-16

19 test pictures, methods A and B (a chain of stages with ridge regressions, since removed): favourite on 9 sheets was
the iPhone result, on 2 each A, B and the original, on 4 none. A and B tied, so A shipped as the simpler method.

## Highlight limit

Each method has its own `protect`: the one at the top of `auto.json` belongs to A, C brings its own. Auto may not let the share of clipped pixels (max(R, G, B) ≥
code 250) of the measure image grow by more than `maxClipIncrease`, and the 99th percentile of the
luminance has the limit `p99Limit`: A applies it to a raised exposure, C to any result that is brighter there than the
photo without Auto.

Method C:

- `maxClipIncrease` 0.002: 0.2 % of the pixels. The limit of A takes the recipe back on 5 of the 33 training pictures
  and does not tell the too bright iPhone results from the others. The blind
  comparison kept the results called too bright within its rule (2 of 24).
- `p99Limit` 0.9468, as for A.

Method A:

- `p99Limit` 0.9468: P99 of the iPhone results. The four results the owner called too bright (claude-post
  e1d-2wv, 2026-12-16: IMG_3985, IMG_3979, IMG_3946, IMG_3949) should lie above, the other results where the
  iPhone raised the exposure below. The two groups overlap; 0.9468 is the value with the fewest pictures on the
  wrong side (4), the lower one on a tie.
- `maxClipIncrease` 0.00012: half the smallest positive clipping growth of a too-bright result (the plan's
  default 0.005 was larger).
- `python3 bench/auto_ab.py check --method a` keeps both limits on all 19 test pictures.

## The slider set W

C sets the sliders of A and those of its recipe (`sliders` in the block `c`), so one tap also replaces an Exposure set
by hand or by an earlier Auto, and a hand Warmth.

`sliders` at the top of `auto.json`, for A: exposure, brilliance, brightness, black_point, saturation, vibrance, tint. The pairs
carry no slider values (the iPhone exports only the rendered image), so `bench/auto_fit.py` fits the slider
models of [point-tone.md](point-tone.md) and [point-colour.md](point-colour.md) to each pair (56 pairs, 4 in Adobe
RGB or ProPhoto skipped; remaining distance 1.38 ΔE2000 on average). W holds the sliders the iPhone moved on at
least 30 % of the pairs. Hand edits confirm the set: a hand exposure of -50 or +50 is replaced by Auto, a hand
Warmth of +50 stays.

## Where each constant comes from

No constant comes from another app.

Section `c` of `auto.json`:

| Constant | Value | Origin |
| --- | --- | --- |
| `recipe` | 8 sliders | fitted to the 33 training pairs by `python3 bench/auto_fit.py recipe`; Highlights and Shadows fell out because the cross-validation is at most 0.01 worse without them |
| `light`, `colour` | mean, std, weights, intercept | the two linear models (ridge, λ = 1) of the same command |
| `maxStrength` | 4 | by hand |

Section `a`. "By hand" means chosen in the plan and checked on five training pictures, never
optimised in a loop.

| Constant | Value | Origin |
| --- | --- | --- |
| `targetMid` | 0.18 | middle grey of photography; the idea of moving the median to a target is darktable's automatic exposure ([exposure.c](https://raw.githubusercontent.com/darktable-org/darktable/master/src/iop/exposure.c), [manual](https://docs.darktable.org/usermanual/development/en/module-reference/processing-modules/exposure/), read 2026-12-16) |
| `biasWeight` | 0.5 | by hand: half of an EXIF exposure compensation is kept as intent |
| `maxEv` | 1.5 | by hand |
| `blackClip`, `blackTarget`, `maxBlack` | 0.005, 0.002, 40 | by hand; the idea of a clip share per end is RawTherapee's Auto Levels ([RawPedia Exposure](https://rawpedia.pixls.us/exposure/), read 2026-12-16) |
| `spreadTarget`, `contrastGain`, `maxContrast` | 2.6, 25, 30 | by hand; contrast from the spread of percentiles 25 and 75, the idea of RawTherapee's octile spread (same source) |
| `hiStart`, `hiGain`, `maxHighlights` | 0.85, 0.6, 40 | by hand; Highlights is not in W, so these stay unused |
| `fusionSigma` | 0.2 | the well-exposedness weight of Mertens et al. 2007, exposure fusion ([IPOL 2018](https://www.ipol.im/pub/art/2018/230/), read 2026-12-16) |
| `darkShare`, `maxShadows` | 0.2, 50 | by hand; Shadows is not in W |
| `shadowsTable` | 11 pairs | measured by `bench/automap.py calibrate` on a grey ramp through the render chain |
| `chromaTarget`, `vibGain`, `maxVibrance`, `satGain` | 0.09, 300, 30, 0 | by hand |
| `brilSpread`, `brilGain`, `maxBrilliance` | 6.0, 10, 30 | by hand |
| `wbP` | 6 | Shades of Gray, Finlayson and Trezzi 2004 ([UEA](https://ueaeprints.uea.ac.uk/23682), read 2026-12-16) |
| `wbMin`, `wbStrength` | 0.01, 0.6 | by hand |
| `maxWb` | 10 | by hand: without it A set Tint to -84 and -67 on a sunset and a low-key picture where the iPhone set 0 |
| `domChroma`, `domDeg`, `domShare` | 0.08, 30, 0.4 | by hand: the gate that leaves a dominant hue alone |

## Data and commands

The pairs, renders, sheets and key lie outside the repository, under `~/Bilder/fructus-auto-1/` on the build
machine (`analysis/ab/`, `blind/`, `blind-key/`). 60 pairs from 2026-12-15: 40 for training, 20 for testing; 19
test pictures were usable.

```
python3 bench/auto_ab.py run --data ~/Bilder/fructus-auto-1 --out ~/Bilder/fructus-auto-1/analysis/ab --jobs 4
python3 bench/auto_ab.py limit --data ~/Bilder/fructus-auto-1 --run ~/Bilder/fructus-auto-1/analysis/ab --write
python3 bench/auto_ab.py sheet --data ~/Bilder/fructus-auto-1 --run ~/Bilder/fructus-auto-1/analysis/ab \
    --out ~/Bilder/fructus-auto-1/blind --key-dir ~/Bilder/fructus-auto-1/blind-key
python3 bench/auto_ab.py check --data ~/Bilder/fructus-auto-1 --run ~/Bilder/fructus-auto-1/analysis/ab --method a
```

`run` measures both methods on every pair. Do not run it on this series to tune C: it holds the test pictures too.
