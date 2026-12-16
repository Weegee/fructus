# Auto decision

Status 2026-12-16: **decided after the visual check; method A goes into the app (plans 007 to 009)**. Auto
computes every value in one pass from statistics of the measure image. Candidate B (a chain of stages with
ridge regressions trained on the iPhone pairs) was measured, judged and removed from the bench.

Pick: a

## Visual check (2026-12-16, blind, owner)

19 test pictures, each as a sheet of four versions in shuffled order: the original, the iPhone result of Auto,
A and B. The owner picked the best version per sheet (claude-post mt7-5zp); the key was resolved afterwards.

| Version | Picked as best |
| --- | --- |
| iPhone Auto | 9 |
| A | 2 |
| B | 2 |
| Original | 2 |
| no favourite | 4 (sheets 3, 7, 12, 13) |

- Rule set before the check: A wins when A and B are level or at most 2 picks apart, otherwise the candidate
  with more picks. A and B tie at 2, so A.
- The answer named no picture as too bright.
- The iPhone result wins most sheets. That is a gap to close, not a reason to copy the iPhone: the owner finds
  some of its results too bright (see the highlight limit). It is recorded as an idea in claude-post.
- The owner found the choice hard on several sheets.

## Side measures

Distance to the iPhone result at 2048 px, mean over the pictures (ΔE2000 per pixel; clipping and P99 at the
512 px size of the measure image). SSIMULACRA2: SKIP, no `ssimulacra2` binary on the build machine.

| Split | Version | ΔE mean | ΔE p95 | Clipped share change | P99 luminance |
| --- | --- | --- | --- | --- | --- |
| test (19) | original | 4.11 | 7.69 | 0 | 0.771 |
| test (19) | A | 5.42 | 8.97 | -0.0236 | 0.695 |
| test (19) | B | 3.06 | 6.11 | -0.0136 | 0.760 |
| test (19) | iPhone | 0 | 0 | -0.0098 | 0.780 |
| train (37) | original | 3.98 | 7.69 | 0 | 0.801 |
| train (37) | A | 6.18 | 10.05 | -0.0147 | 0.686 |
| train (37) | B | 3.05 | 6.03 | -0.0158 | 0.790 |
| train (37) | iPhone | 0 | 0 | -0.0178 | 0.808 |

B is closer to the iPhone, A is darker in the highlights; in the blind check neither was preferred.

## Highlight limit

`protect` in `auto.json` holds for every method: Auto may not let the share of clipped pixels (max(R, G, B) ≥
code 250) of the measure image grow by more than `maxClipIncrease`, and a raised exposure stops where the 99th
percentile of the luminance reaches `p99Limit`.

- `p99Limit` 0.9468: P99 of the iPhone results. The four results the owner called too bright (claude-post
  e1d-2wv, 2026-12-16: IMG_3985, IMG_3979, IMG_3946, IMG_3949) should lie above, the other results where the
  iPhone raised the exposure below. The two groups overlap; 0.9468 is the value with the fewest pictures on the
  wrong side (4), the lower one on a tie.
- `maxClipIncrease` 0.00012: half the smallest positive clipping growth of a too-bright result (the plan's
  default 0.005 was larger).
- `python3 bench/auto_ab.py check --method a` keeps both limits on all 19 test pictures.

## The slider set W

`sliders` in `auto.json`: exposure, brilliance, brightness, black_point, saturation, vibrance, tint. The pairs
carry no slider values (the iPhone exports only the rendered image), so `bench/auto_fit.py` fits the slider
models of [point-tone.md](point-tone.md) and [point-colour.md](point-colour.md) to each pair (56 pairs, 4 in Adobe
RGB or ProPhoto skipped; remaining distance 1.38 ΔE2000 on average). W holds the sliders the iPhone moved on at
least 30 % of the pairs. Hand edits confirm the set: a hand exposure of -50 or +50 is replaced by Auto, a hand
Warmth of +50 stays.

## Where each constant comes from

Section `a` of `auto.json`. "By hand" means chosen in the plan and checked on five training pictures, never
optimised in a loop. No constant comes from another app.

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

The run of the check (commit 6b44f78) still measured B; `bench/auto_ab.py` now measures A only.
