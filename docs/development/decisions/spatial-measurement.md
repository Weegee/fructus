# Sharpness and Vignette: measurement evidence

Evidence for [sharpness.md](sharpness.md) and [vignette.md](vignette.md). Run on 2026-12-01
with `bench/spatial_ab.py` on Mesa 26.3.1, AMD Radeon RX 6800 XT (radeonsi). The iPhone data
are the exports of the series in [measurements-results.md](../measurements-results.md): A45 to A48
(Sharpness 25 to 100) and A57 to A60 (Vignette −100 to +100). Own photos are not used.

The Sharpness figures here are at σ 1.72 px; the chain has used 1.38 px since 2026-12-29
([sharpness.md](sharpness.md), Radius).

## Method

- Each candidate renders the original test image through `linearize`, its own passes and the
  `output` pass of `core/render` (dither 0 for Sharpness). The result goes through a Display P3
  and JPEG 4:2:0 round trip with the quantisation tables of the iPhone export, so that the
  chroma loss of the export does not count as error.
- Error: RMS over all channels of the code difference (sRGB curve of linear sRGB), inside the
  test regions of the layout with a 4 px margin: `noise` is the three grey noise patches,
  `noise rgb` the patch with independent channels, `steps` the six contrast steps, `edge` the
  slanted and the hard edge, `star` the Siemens star, `lines` the 1 to 6 px lines.
- Halo: overshoot and undershoot of the edge spread function of the 60/190 slanted edge as a
  fraction of its contrast, in codes. The dark side is clipped near code 0, so only the
  overshoot tells the candidates apart.
- Vignette: mean luminance of the flat background in 40 radius bins, error in code steps.
- Radius test: a synthetic 4032 x 3024 image (1/f field and three soft edges, made by the
  tool) sharpened at full size and scaled to 2048 px by box filter, against the same image
  scaled first and sharpened at 2048 px.

```sh
python3 bench/spatial_ab.py sharpness --manifest MANIFEST --results EXPORT_DIR
python3 bench/spatial_ab.py vignette --manifest MANIFEST --results EXPORT_DIR
python3 bench/spatial_ab.py scale
python3 bench/spatial_ab.py bands
python3 bench/spatial_ab.py time
```

## What the iPhone does on the Sharpness test targets

- Noise patches follow a Gaussian unsharp mask on the codes: out minus in against in minus
  blur (sigma 1.72) has slope 1.74 to 1.88 at v 50 (amount 1.79), within 8 % for both signs.
- Noise with independent channels is sharpened on the luma only (RMS 3.4 to 3.9 against 17.6
  for a per-channel mask in a NumPy check).
- Steps of 4 to 32 codes: the dark side gets the undershoot of the mask, the bright side none
  (overshoot 0.0 % at every contrast up to 64 codes). Steps of 128 codes: no halo.
- The 15/240 edge: no halo, and the pixel next to the edge is a mid value (rise width 0.84 to
  1.55 px). 1 px dark lines on light turn light (Michelson 0.99 to 0.07 at v 50 and above);
  the star at radius 20 px falls from 0.87 to 0.31 (v 100).

## Sharpness

Candidates: a luma, a-thr luma with a threshold of 2 codes, a-lin luma on linear light,
b per channel, c luma with a halo limit of 0.4 of the local 7 x 7 range, d luma with the detail
cut to 21 codes.

```
RMS error against the iPhone export, code steps, mean over v 25/50/75/100
candidate  noise  noise rgb  steps  edges   star  lines
a           2.53       3.85   3.50   5.45  29.59  11.35
a-thr       4.17       4.20   3.17   5.39  29.52  11.32
a-lin       5.40       4.54   4.00   5.74  32.72  11.40
b           2.53       5.56   3.50   5.45  29.59  11.35
c           4.86       4.61   3.06   5.35  29.58  11.32
d           2.72       3.85   3.02   5.31  29.57  11.35

Halo at the 60/190 edge: overshoot / undershoot as a fraction of the contrast, per v
                v25          v50          v75         v100
iPhone  0.08 / 0.38  0.29 / 0.45  0.34 / 0.45  0.36 / 0.44
a       0.29 / 0.29  0.50 / 0.46  0.50 / 0.46  0.49 / 0.46
a-thr   0.28 / 0.28  0.50 / 0.46  0.50 / 0.46  0.50 / 0.46
a-lin   0.17 / 0.46  0.35 / 0.46  0.39 / 0.46  0.42 / 0.46
b       0.29 / 0.29  0.50 / 0.46  0.50 / 0.46  0.49 / 0.46
c       0.29 / 0.29  0.41 / 0.41  0.41 / 0.41  0.41 / 0.41
d       0.13 / 0.13  0.29 / 0.29  0.33 / 0.33  0.34 / 0.35

Noise gain (sigma 10 patch, std after / before), per v
         v25   v50   v75  v100
iPhone  1.80  2.76  3.02  3.18
a       1.77  2.71  2.96  3.11
a-thr   1.65  2.43  2.64  2.77
a-lin   1.83  3.09  3.44  3.65
b       1.77  2.71  2.96  3.11
c       1.76  2.39  2.51  2.58
d       1.75  2.66  2.90  3.05
```

Radius, preview against export, code steps (candidates a and d):

```
Preview (sharpened at 2048 px) against export (sharpened at full size, then scaled to 2048 px), code steps
cand     v    radius   rms  p99.9  max
a      v50  relative  0.93    3.0    8
a      v50  absolute  5.87   20.0   37
a     v100  relative  1.04    4.0    9
a     v100  absolute  7.20   24.0   46
d      v50  relative  0.93    3.0    8
d      v50  absolute  5.87   20.0   27
d     v100  relative  1.04    4.0    9
d     v100  absolute  7.20   24.0   33
```

## Vignette

```
Radial profile of the flat background, error against the iPhone, code steps
v        shape    max   rms  mean abs
v-100   circle   2.49  0.62      0.29
v-100  ellipse   9.30  3.54      2.17
v-50    circle   1.13  0.34      0.17
v-50   ellipse   6.80  2.46      1.47
v+50    circle   0.59  0.14      0.08
v+50   ellipse   7.55  2.63      1.60
v+100   circle   2.53  0.55      0.29
v+100  ellipse  12.15  4.17      2.59

Refit of strength, r0, r1 to the same profile
v                table            refit   rms
v-100  2.500 0.62 1.12  2.520 0.62 1.12  0.18
v-50   2.200 0.63 1.16  2.212 0.63 1.16  0.15
v+50   0.830 0.47 1.06  0.830 0.47 1.06  0.12
v+100  0.955 0.46 1.00  0.957 0.46 1.00  0.45
```

Banding on flat grey (`rms8` in code steps, `jump` the largest step between neighbours):

```
Vignette on flat grey: distinct codes, error after averaging 8 x 8 pixels (rms8, code steps), largest jump between neighbours on the centre row
grey     v  dither  codes   rms8  jump
40    -100       0     48  0.087     1
40    -100       1     48  0.032     1
40     +50       0     28  0.163     1
40     +50       1     29  0.040     1
40    +100       0     38  0.142     1
40    +100       1     39  0.041     1
118   -100       0    115  0.053     1
118   -100       1    117  0.031     1
118    +50       0     67  0.105     1
118    +50       1     67  0.041     1
118   +100       0     97  0.086     1
118   +100       1     97  0.041     1
200   -100       0     56  0.041     1
200   -100       1     56  0.028     1
200    +50       0    108  0.081     1
200    +50       1    109  0.041     1
200   +100       0    156  0.067     1
200   +100       1    158  0.042     2
```

GPU time of the passes:

```
GPU time of the candidate passes, ms, median of 9
size             sharpen a  sharpen b  sharpen c  sharpen d  vignette
preview 2048 px        1.7        1.5        2.1        1.7       0.5
12 MP                  6.6        6.8        8.3        6.8       1.1
50 MP                 17.1       15.6       16.7       14.6       2.9
```
