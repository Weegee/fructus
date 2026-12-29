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
| 1, 2, 3, 4 | the 33 x 33 x 33 tables D01 to D04 of the iPhone series (local, not in the repository) | the grey diagonal of the table gives the tone curve; recipes in measurements-evidence.md, Filters |
| 11, 12 | tables D07 and D09 | channel mix 0.222 / 0.707 / 0.071 and 0.25 / 0.80 / -0.05, equal rows, no chroma |
| 5 to 10 | the recipe evaluated on the node grid by `css.py` | CSSgram values (MIT, `bench/filter/CSSGRAM-LICENSE.md`) in `css_recipes.json` |
| 13 | its own recipe in `css_recipes.json` | contrast 1.12, saturation 1.2, brightness 1.06, cool overlay, light vignette and grain |

Only fitted parameters stay in the repository: the look files hold the parameters and the error, never a
table value. CSS recipes run on sRGB codes: first the layers in file order, then the filter functions
([Filter Effects](https://www.w3.org/TR/filter-effects-1/): an element and its descendants are
rendered as one group and the filter applies to the group, overlays included). Gradients are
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

- The identity look is 6.66 off table D01. The documented recipe error of measurements-evidence.md (0.64 to 3.6
  with sectors) is met; `punch` is the worst of the iPhone looks at 3.40.
- Where the error sits (`punch`): the lightness of saturated colours at mid tones (mean 3.0 to 4.0 in L x 100
  for input L 0.35 to 0.7), not the grey axis. A tone curve per Oklab L, per luminance ratio or per channel
  gave 5.5, 5.3 and 5.0 on tone alone, so the domain is not the cause; the filter's lightness depends on hue and
  chroma more than the 12 sectors express. A sector gain on L would be the next parameter.
- The tables are fitted to Display P3 exports, which cannot hold colours outside P3; `look.frag` does
  not clip, and the errors above count that. With its output clipped to P3, the mean error of the
  saturated nodes (largest minus smallest input code at least 0.75) falls from 3.24 to 2.83 for look 1,
  2.80 to 2.54 for look 2 and 2.89 to 2.67 for look 3; looks 4, 11 and 12 do not change.
  `LIBGL_ALWAYS_SOFTWARE=1 python3 -I ~/Bilder/fructus-messreihe/auswertung/offene-punkte/filter_p3_corners.py .`
  (script outside the repository, run from its root).
- The table method models the 4:2:0 chroma of the exports; its own error is 0.05 to 0.17 mean on
  synthetic data (measurements-evidence.md).

## Timing

`python3 bench/filter_ab.py time`: 12 MP (4000 x 3000), median of nine runs, look pass plus output pass,
without the linearize pass that every render shares. The first run of 2026-12-01 gave 2.2 to 2.6 ms per look
while the machine was busy with other work; the rerun on the idle machine gave the values below.

| Pass | GPU ms |
| --- | --- |
| each of the 13 looks | 1.0 to 1.3 |
| Gym, all stages | 30.5 |
| of which denoise (wavelet, 5 levels) | 26.0 |
| local tone: guide and apply | 2.8 |
| sharpening (4 passes) | 3.5 |
| skin, toning, vignette and output pass | 1.0 |

The stage rows are single-stage runs and do not add up to the total. The sharpening and the local tone use the
candidate shaders of M3 unchanged (`bench/candidates/`).

## Gym: how it was checked and tuned

Photos: `gym-1` to `gym-8` (public: bodybuilders, a stage show, an outdoor workout, a dim noisy gym, a face
close-up; light to dark skin) and an own photo of the user. Each at Gym 25, 50, 75, 100 next to the original, and
at 200 % crops of skin, a skin edge and the background (`filter_ab.py sheet`). Measures per photo at 1600 px
(scratch script, not in the repository), all against the unfiltered photo:

- skin = Oklab hue within 20 degrees of 52, chroma 0.03 to 0.18, lightness 0.25 to 0.92 of the input; hue shift,
  chroma ratio and lightness change are means over these pixels;
- skin texture = mean local standard deviation of luma (7 x 7) on skin, output over input;
- noise gain = standard deviation of luma minus its blur (sigma 1.5) in flat areas (gradient and local deviation
  low), output over input;
- halo = mean and 99th percentile of the luma overshoot beyond the local range (7 x 7) of the same picture without
  stages 3 and 4, on edges with a gradient above 12 codes (shadow deepening is a monotone change, not a halo);
- crush = share of pixels below code 8 in the output minus in the input.

Stage by stage at Gym 100, first version, mean over the 9 photos (the stage alone):

| Stage | Skin hue | Skin chroma | Skin texture | Noise gain | Note |
| --- | --- | --- | --- | --- | --- |
| 1 denoise 1.4 | 0.0 | 1.00 | 0.68 | 0.36 | the cause of waxy skin and soft beards |
| 2 shadows | 0.0 | 0.90 | 1.03 | 0.99 | takes 10 % of the chroma, L -0.039 |
| 3 local contrast | 0.0 | 1.00 | 1.06 | 1.08 | |
| 4 sharpening | 0.0 | 1.00 | 1.07 | 1.07 | |
| 5 skin | -0.05 | 1.06 | 0.95 | 1.06 | |
| 6 toning | -0.21 | 0.97 | 0.99 | 1.00 | hue shift on skin |
| 7 vignette | 0.0 | 1.00 | 1.00 | 0.99 | |

Findings on the sheets of the first version: Gym 100 made skin and hair smooth and soft (denoise), dark brown
skin went cold and nearly black in the shadows (the skin rule started at L 0.25, the cool tint hit dark skin),
skin lost chroma, fine beard hair lost crispness. No halos at body edges were visible, noise did not rise.

Changes and why:

| Change | Why |
| --- | --- |
| denoise threshold 1.4 to 0.5 | skin texture 0.74 to 0.86, noise gain stays 0.74 at Gym 100 |
| shadow offsets about halved, black end 1 code | crush at Gym 100 1.8 to 1.0 points, no cold black skin, less chroma loss |
| local contrast gains 0.20 to 0.17 | 99th percentile halo 1.8 to 1.5 codes with the other changes |
| sharpening limit 12 to 8 codes | tighter halo limit |
| skin chroma gain 1.05 to 1.15 | skin chroma ratio 0.92 to 1.06 (the shadow stage took 10 %) |
| skin window starts at L 0.10 (was 0.25) | dark skin keeps its hue and is not tinted cold |
| split tint about two thirds | smaller hue shift on skin, -0.78 to -0.10 degrees |
| new: 30 % of the detail of local contrast and sharpening taken back on skin, 40 % more on strongly coloured skin and in very bright areas | faces and flushed skin stay natural without a mask; one extra texture read in the last pass, no cost visible in the timing |

## Gym: second tuning (2026-12-01)

Goal: skin a little warmer and healthier, the body more defined, never unreal. Only an own photo of the user was
used (the stock photos are no longer the basis); its sheets, renders and numbers stay outside the repository.

What the research gave (own words; V = verified in the source read):

| Finding | Effect on the filter | Source |
| --- | --- | --- |
| People raise skin colour a little when asked to make a face look healthier: about +1.2 in L*, +1.6 to +2.4 in a*, +1.3 to +5.3 in b* (V) | the warm pull is sized to give +1 in a* and +2 in b* at Gym 100; lightness is not lowered much (skin darkening 5 % to 1 %) | https://pmc.ncbi.nlm.nih.gov/articles/PMC2780675, https://pmc.ncbi.nlm.nih.gov/articles/PMC2659803, https://pmc.ncbi.nlm.nih.gov/articles/PMC6594203 |
| A colour change of a face is noticed from about 1.5 in dE*ab, lightness is the most sensitive axis (V, simulated faces) | the shift stays small; Gym 50 is near the threshold | https://www.jstage.jst.go.jp/article/jpr/62/4/62_503/_article |
| Skin hue sits on one line for all skin tones, moves should be small. Converted to Oklab, the video skin tone line lies at 40 to 57 degrees, depending on the vectorscope axes (computed, note below) | pull towards 40, hard limit 46; the window centre of 32 follows the own photo (below), not this line | https://bottosson.github.io/posts/oklab/ |
| Retouchers get definition by burning shadows that exist and by restrained mid-frequency contrast (unsharp mask at 5 to 20 % amount and 30 to 100 px radius, clarity up to about +15, skin at 0 to -10) (V) | local contrast on luma only, guide scale 5 % of the long edge, taken back on skin only to a small degree | https://fstoppers.com/lightroom/enhance-muscle-definition-burning-directly-lightroom-43412, https://fstoppers.com/post-production/5-reasons-your-photos-look-fake-and-how-fix-them-720150, https://cdn.cambridgeincolour.com/tutorials/local-contrast-enhancement.htm |
| Tells of over-processing: halos at strong edges, crunchy beard and hair, plastic skin, orange skin (saturation +40), crushed blacks (V) | halo limit and noise threshold on the sharpening, texture kept on skin, hue limit, shadow offsets capped | https://fstoppers.com/lightroom/10-lightroom-mistakes-are-ruining-your-photos-900338 |
| Halos come from a smoothed base layer that is wrong at an edge; the guided filter keeps edges and stays stable even at five times detail (V) | edge-aware guide (guided filter) kept; no large-radius Gaussian | https://people.csail.mit.edu/fredo/comp-photo-book/05-edges-matter-07-guided-image-filtering.html, https://ar5iv.labs.arxiv.org/html/1505.00996 |

The hue of the line: 123 degrees in Cb/Cr gives 40 (Rec. 601) or 44 to 46 (Rec. 709), the NTSC I axis 54
to 57 (`python3 -I ~/Bilder/fructus-messreihe/auswertung/offene-punkte/skin_line_hue.py .`,
script outside the repository, run from its root).

No study was found that tests contrast, tan or sharpness on male body photos, and no source gives warm-grade or
vignette values for physique photos (gaps; the numbers above are tuned by eye). The sources conflict on tans: one
study prefers yellowish (carotenoid) colouring over a melanin tan, tutorials either raise or lower the hue of
orange. The filter therefore moves skin towards red-yellow along its own hue and does not darken it.

What the first version got wrong on the own photo (numbers in [filters.md](filters.md)): the skin was at a hue of
13 degrees and outside the window at 52 +- 28, so the protection never worked there; the cool shadow tint turned
skin grey; the guide at 3 % scale and gains up to 17 % left the arms flat. Changes: window centre 52 to 32 and
widths 12/28 to 22/46, hue pull of 8 degrees towards 40 with a limit of 46, no cool tint on skin, guide 3 % to 5 %,
local contrast gains about doubled in the upper mids (0.17/0.15/0.10/0.07/0.035/0 to 0.34/0.34/0.30/0.25/0.12/0.04),
the share of the skin keep that applies to local contrast is 0.2 (one extra read, the definition on skin stays), skin
darkening 5 % to 1 %, chroma window starts at 0.008 instead of 0.015.

Measures (script not in the repository), skin = Oklab hue -12 to 30 degrees, chroma 0.015 to 0.10, lightness 0.40 to
0.92 of the input, eroded by 3 px: hue shift and chroma ratio in Oklab, da*, db*, dL* in CIELAB (D65), local contrast
= standard deviation of luma minus its Gaussian blur at sigma 3 % of the long edge, output over input, halo = the
99th percentile of the overshoot of Oklab L x 255 beyond the 7 x 7 range of the same picture without stages 3 and 4 on
edges, clipped and crushed share as in the table above. Old and new are both rendered raw at 1600 px.

## Gym: third tuning (2026-12-01)

Verdict on the second tuning, in the user's words: the skin may be a little warmer and healthier, otherwise
content. Target at Gym 100: da* +2.0 to +2.4, db* +3.5 to +4.5, dL* 0 to +1 (the research above), hue limit 46 kept,
beard and hair not further towards orange. Same photo, same measure and skin mask as above, plus a beard mask (the
dark and mid warm pixels, hue 30 to 75 degrees, chroma above 0.038, lightness below 0.62, of the lower face).

What was tried and found (Gym 100, skin mean):

| Step | da*, db*, dL* | Hair and beard |
| --- | --- | --- |
| second tuning | +1.1, +2.0, -2.9 | hue +2.9 |
| pull 8 to 14 degrees, chroma 1.15 to 1.30, lightness 1 % darker to 3 % lighter | +2.0, +4.0, -0.8 | hue +5.5, chroma 1.18: too orange |
| pull starts 8 degrees below the target (was 0), full at 24 | +1.9, +3.4, -0.8 | hue +2.5 |
| more pull (18 to 22) | da* falls to 0.9 | the pull turns the hue towards yellow and takes red away |
| chroma 1.37 on lit skin, 1.15 below lightness 0.45 | +2.1, +4.1, +0.3 | hue +2.9, chroma 1.05 |

More hue pull gives b* but takes a* away, so the redness comes from chroma and the highlight tint (0.004/0.010 to
0.006/0.015), the yellow from the pull. The old pull had no start: hair at a hue of 30 got half of it. Skin dark
factor 1 % to -5 % (a lift) brings dL* from -2.9 to +0.3 (the other stages darken skin too; which of them was not measured). Skin chroma ratio 1.36 is high next to the Oklab chroma of the
first rounds (1.18) but the CIELAB shift is what the studies measure and it stays inside their range; the rosy cheeks
at Gym 100 are the cost and the thing to watch on the next photo. Skin texture, halo and crush were not measured again
(stages 1 to 4 did not change).

## Sheets and photos

`python3 bench/filter_ab.py sheet`: per photo `looks-NAME.jpg` with the original, the 13 looks at strength 100 and
Gym at 50 and 100; for the photos named `gym-` and `portrait-` also `gym-NAME.jpg` (original and Gym 25, 50,
75, 100, whole picture) and `gym-NAME-detail.jpg` (three crops at 200 %: original, Gym 50, Gym 100). The crops
are named in `crops.json` in the photo folder (`{"name": [["Gesicht", 0.4, 0.2], ...]}`, fractions of width and
height) or picked by the skin colour. Sixteen public photos (CC0, public domain, CC BY, CC BY-SA) are in
`~/Bilder/fructus-filter/images/` with `LICENCES.md`, the sheets in `~/Bilder/fructus-filter/sheets/`; the
sheets of an own photo of the user are written to a separate folder and are not shared. None of it is in the
repository.
