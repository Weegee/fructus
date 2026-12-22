# Local sliders: measurements of the candidates (M3)

Evidence for [shadows-brilliance.md](shadows-brilliance.md), [definition.md](definition.md) and
[noise-reduction.md](noise-reduction.md). Draft of 2026-12-01; the visual check of round one is done (results in the decisions), round two is pending.
The tables below are the run before the colour fix; the fixed `mod` and `det` are in `local-ab-2` and in the decisions.

## Data and versions

- **Inputs:** the synthetic test images of the series, 4032 x 3024, 8-bit sRGB: A15, A16 (Shadows +50,
  +100), A05 to A08 (Brilliance), A49 to A52 (Definition), A53 to A56 (Noise Reduction). The reference is
  the phone result of the same edit ([measurements-results.md](../measurements-results.md)), read as Display P3,
  converted to linear sRGB and encoded again with clipping. No own photos.
- **Machine:** AMD Radeon RX 6800 XT, Mesa 26.3.1, OpenGL ES 3.2, EGL surfaceless; Python 3.14.10, numpy
  2.5.5, Pillow 13.0.0, PyOpenGL 3.1.10. GPU time is wall time between two `glFinish` calls, second run, for
  linearize, candidate and output pass on 12 MP; no upload, no read-back. Times on the phone are unknown.
- **Tool:** `bench/local_ab.py run`, shaders in `bench/candidates/`, tests in `bench/tests/test_local.py`.
  The input and output passes are the app's own `linearize.frag` and `output.frag` (dither off, so the
  banding numbers are the worst case: the app's dither of one step adds codes between the steps).
- **Licences:** all code is new, GPL-3.0-or-later; nothing is copied from darktable, RawTherapee or GEGL.
  Ideas: the tone equalizer and its guided-filter mask (darktable, GPL-3.0-or-later), the guided filter and its
  upsampling (He et al. 2010, He and Sun 2015), the local Laplacian filter (Paris et al. 2011, Aubry et al.
  2014), non-local means (Buades et al. 2005), the a trous wavelet (Starck and Murtagh). No IPOL code.
  Patents: the local Laplacian filter lost the comparison and is not in the app, only in `bench/candidates/`. A
  search on 2026-12-22 found no patent on the filter itself, but could not read the US claims or any legal status,
  so it clears nothing; repeat it in the registers before the filter goes into the app. No patent search was made
  for the other candidates.

## Candidates

| Name | Slider | What it does | Parameters |
| --- | --- | --- | --- |
| `te` | Shadows, Brilliance | gain in EV from a guided-filter mask of the log luminance | sigma 120/4032, edge 0.6 EV |
| `llf` | Shadows, Brilliance, Definition | local Laplacian, 12 intensity samples, remap with the model tables | sigma_r 0.10, up to 9 levels |
| `mod` | Shadows, Brilliance | out = m + a(m) + k(m)(in - m) in codes, m from the guide | sigma 120/4032, edge 0.05 |
| `det` | Definition | gain on in - m, m from the guide | sigma 170/4032, edge 0.10 |
| `wav` | Noise Reduction | a trous wavelet, 5 levels, soft threshold from the local noise level | chroma 1.4 x luma |
| `nlm` | Noise Reduction | non-local means, 3 x 3 patch, 11 x 11 window, same noise level | chroma 1.4 x luma |

The guide is computed once at 512 px on the long edge (area average, guided filter with Gaussian windows)
and applied at full size with the upsampled coefficients (a, b), so radii are fractions of the image size.
The local noise level is 1.408 times the local mean of the finest wavelet level, capped at 12.75 codes.

## Method

- **Calibration:** per candidate and slider value one strength, found by bisection so that a target equals
  the phone's. Shadows and Brilliance: mean luminance code change over wedges, chart, gamut patches and the two
  flat regions. Definition: mean absolute change over edges, star and lines. Noise Reduction: luminance noise
  left on the sigma 4 patch. A strength with `!` did not reach its target within the search range.
- **Metrics:** edges, ramps, star and patches are measured by the code of
  [`bench/measurements/analysis.py`](../../../bench/measurements/analysis.py), the same as for the phone.
  Halo width: the farthest distance from the edge, within 70 px, where the deviation from the plateau is at
  least 1 % of the edge contrast. Distance to the phone: luminance code difference below the top strip.
- **Blind sheets:** `bench/local_ab.py sheet` sends each candidate through the path of the phone result first
  (Display P3, JPEG 4:2:0 with the quantisation tables and ICC profile of the matching export, same decode); the
  metrics stay on the uncompressed renders. The label key goes to `--key-dir`, never into the sheet folder.
- **Pass marks** T-ART-1 and T-ART-2 as in [measurements-results.md](../measurements-results.md): at least 224
  codes, largest step 4, overshoot at most 2 % (5 % for Shadows +), width at most 30 px. The phone itself
  fails T-ART-2 for Definition 50 to 100 because its halo reaches 70 px.

## Results

### Shadows +50

| candidate | strength | mean change | halo o/u % | width px | codes/step | noise x | hue max | clip % | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | +4.5 | 0.2/0.2 | 0 | 251/3 | 1.04 | 2.5 | 0.70 | - | - | 1+ 2+ |
| te | 0.46 | +4.5 | 0.1/0.0 | 0 | 243/2 | 0.98 | 4.9 | 1.14 | 2.9/43 | 3 | 1+ 2+ |
| llf | 0.21 | +4.5 | 1.3/0.1 | 68 | 250/2 | 1.01 | 1.3 | 1.21 | 3.9/31 | 32 | 1+ 2- |
| mod | 0.22 | +4.5 | 0.0/0.0 | 0 | 243/2 | 0.95 | 4.5 | 1.10 | 3.1/40 | 3 | 1+ 2+ |

### Shadows +100

| candidate | strength | mean change | halo o/u % | width px | codes/step | noise x | hue max | clip % | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | +15.3 | 0.3/0.9 | 0 | 240/4 | 1.40 | 8.7 | 0.81 | - | - | 1+ 2+ |
| te | 1.47 | +15.3 | 0.2/0.1 | 0 | 209/3 | 0.95 | 13.0 | 2.78 | 9.8/93 | 3 | 1- 2+ |
| llf | 0.78 | +15.3 | 3.7/0.3 | 70 | 228/2 | 1.10 | 4.4 | 3.57 | 12.9/95 | 31 | 1+ 2- |
| mod | 0.80 | +15.3 | 0.2/0.1 | 0 | 215/2 | 0.85 | 12.2 | 2.88 | 10.7/87 | 3 | 1- 2+ |

### Brilliance -100

| candidate | strength | mean change | halo o/u % | width px | codes/step | noise x | hue max | clip % | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | -10.3 | 2.1/0.0 | 70 | 253/2 | 1.10 | 13.3 | 1.40 | - | - | 1+ 2- |
| te | 2.55 | -10.2 | -2.7/0.1 | 0 | 172/3 | 0.76 | 1.1 | 15.25 | 22.2/105 | 3 | 1- 2+ |
| llf | 1.39 | -10.2 | 3.1/0.7 | 7 | 250/2 | 0.99 | 1.1 | 2.60 | 15.0/79 | 20 | 1+ 2- |
| mod | 2.76 | -10.2 | 0.0/-0.0 | 0 | 188/2 | 1.16 | 2.6 | 22.28 | 14.8/116 | 3 | 1- 2+ |

### Brilliance -50

| candidate | strength | mean change | halo o/u % | width px | codes/step | noise x | hue max | clip % | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | -4.1 | 1.3/0.5 | 13 | 256/1 | 0.83 | 5.5 | 1.24 | - | - | 1+ 2+ |
| te | 1.32 | -4.1 | -1.2/0.0 | 0 | 203/2 | 0.88 | 2.8 | 11.67 | 15.6/71 | 3 | 1- 2+ |
| llf | 0.55 | -4.1 | 0.8/0.3 | 0 | 254/2 | 0.99 | 0.6 | 0.42 | 7.5/50 | 20 | 1+ 2+ |
| mod | 1.26 | -4.1 | 0.0/0.0 | 0 | 227/2 | 1.07 | 1.6 | 3.28 | 7.3/66 | 3 | 1+ 2+ |

### Brilliance +50

| candidate | strength | mean change | halo o/u % | width px | codes/step | noise x | hue max | clip % | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | +4.4 | -0.0/0.2 | 0 | 240/2 | 1.18 | 5.6 | 0.75 | - | - | 1+ 2+ |
| te | 0.79 | +4.3 | 2.9/0.1 | 59 | 205/2 | 0.96 | 8.2 | 2.16 | 8.8/93 | 3 | 1- 2- |
| llf | 0.21 | +4.4 | 0.0/-0.1 | 0 | 248/2 | 1.01 | 1.6 | 1.24 | 9.6/90 | 21 | 1+ 2+ |
| mod | 0.49 | +4.4 | 1.4/0.1 | 42 | 226/2 | 0.95 | 6.8 | 1.73 | 7.5/106 | 3 | 1+ 2- |

### Brilliance +100

| candidate | strength | mean change | halo o/u % | width px | codes/step | noise x | hue max | clip % | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | +8.4 | -1.1/0.4 | 0 | 230/4 | 1.29 | 9.7 | 1.05 | - | - | 1+ 2+ |
| te | 1.32 | +8.4 | 4.6/0.1 | 70 | 169/3 | 0.95 | 12.4 | 3.82 | 12.6/122 | 3 | 1- 2- |
| llf | 0.44 | +8.4 | 1.5/0.1 | 70 | 241/2 | 1.02 | 3.1 | 2.34 | 18.9/113 | 32 | 1+ 2- |
| mod | 0.97 | +8.4 | 1.7/0.2 | 12 | 198/2 | 0.91 | 11.2 | 3.45 | 12.9/145 | 3 | 1- 2+ |

### Definition 25

| candidate | strength | abs change | star x | halo o/u % | width px | codes/step | noise x | hue max | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 3.69 | 1.01 | 0.9/0.1 | 0 | 255/2 | 1.08 | 1.9 | - | - | 1+ 2+ |
| det | 0.30 | 3.69 | 1.01 | 0.6/0.3 | 0 | 252/2 | 1.20 | 1.5 | 2.0/40 | 3 | 1+ 2+ |
| llf | 0.17 | 3.69 | 1.01 | 0.6/-0.1 | 0 | 256/1 | 1.15 | 1.5 | 2.0/40 | 32 | 1+ 2+ |

### Definition 50

| candidate | strength | abs change | star x | halo o/u % | width px | codes/step | noise x | hue max | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 7.43 | 1.02 | 1.6/-0.1 | 70 | 256/1 | 1.21 | 3.3 | - | - | 1+ 2- |
| det | 0.60 | 7.43 | 1.02 | 1.3/0.4 | 27 | 256/1 | 1.41 | 2.9 | 3.7/45 | 4 | 1+ 2+ |
| llf | 0.34 | 7.43 | 1.01 | 0.7/-0.2 | 0 | 256/1 | 1.30 | 2.8 | 3.7/40 | 28 | 1+ 2+ |

### Definition 75

| candidate | strength | abs change | star x | halo o/u % | width px | codes/step | noise x | hue max | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 10.67 | 1.03 | 2.5/-0.2 | 70 | 255/2 | 1.33 | 4.6 | - | - | 1+ 2- |
| det | 0.89 | 10.67 | 1.02 | 2.0/0.6 | 63 | 256/1 | 1.62 | 1.4 | 5.3/53 | 3 | 1+ 2- |
| llf | 0.49 | 10.66 | 1.02 | 1.2/-0.3 | 1 | 255/2 | 1.43 | 1.4 | 5.3/45 | 28 | 1+ 2+ |

### Definition 100

| candidate | strength | abs change | star x | halo o/u % | width px | codes/step | noise x | hue max | dist mean/max | ms | T1/T2 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 13.47 | 1.03 | 2.9/-0.2 | 70 | 256/1 | 1.45 | 6.9 | - | - | 1+ 2- |
| det | 1.25 | 13.47 | 1.02 | 2.5/0.8 | 70 | 256/1 | 1.87 | 1.8 | 6.7/58 | 3 | 1+ 2- |
| llf | 0.65 | 13.47 | 1.02 | 1.4/-0.3 | 1 | 256/1 | 1.58 | 1.7 | 6.8/61 | 30 | 1+ 2+ |

### Noise Reduction 25

| candidate | strength | luma s4 | luma s10 | dark s6 | rgb8 luma | rgb8 chroma | star x | halo o/u % | dist mean/max | ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 0.29 | 0.57 | 0.26 | 0.29 | 0.15 | 1.00 | 0.3/0.1 | - | - |
| wav | 1.24 | 0.29 | 0.28 | 0.29 | 0.28 | 0.15 | 0.97 | 0.0/0.0 | 0.9/52 | 17 |
| nlm | 0.43 | 0.29 | 0.28 | 0.28 | 0.58 | 0.51 | 1.00 | 0.0/0.0 | 0.3/45 | 16 |

### Noise Reduction 50

| candidate | strength | luma s4 | luma s10 | dark s6 | rgb8 luma | rgb8 chroma | star x | halo o/u % | dist mean/max | ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 0.14 | 0.16 | 0.15 | 0.15 | 0.11 | 0.99 | 0.1/0.0 | - | - |
| wav | 1.76 | 0.14 | 0.14 | 0.16 | 0.14 | 0.05 | 0.95 | 0.0/0.0 | 1.1/71 | 15 |
| nlm | 0.59 | 0.14 | 0.14 | 0.14 | 0.26 | 0.21 | 1.00 | 0.0/0.0 | 0.4/54 | 17 |

### Noise Reduction 75

| candidate | strength | luma s4 | luma s10 | dark s6 | rgb8 luma | rgb8 chroma | star x | halo o/u % | dist mean/max | ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 0.10 | 0.12 | 0.11 | 0.11 | 0.08 | 0.99 | 0.1/0.1 | - | - |
| wav | 2.04 | 0.10 | 0.09 | 0.12 | 0.09 | 0.03 | 0.94 | 0.0/0.0 | 1.2/80 | 18 |
| nlm | 12.00! | 0.10 | 0.10 | 0.10 | 0.10 | 0.10 | 0.29 | 0.0/0.0 | 3.5/203 | 16 |

### Noise Reduction 100

| candidate | strength | luma s4 | luma s10 | dark s6 | rgb8 luma | rgb8 chroma | star x | halo o/u % | dist mean/max | ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| phone | - | 0.07 | 0.11 | 0.09 | 0.09 | 0.05 | 0.98 | 0.0/0.1 | - | - |
| wav | 2.24 | 0.07 | 0.07 | 0.10 | 0.07 | 0.02 | 0.93 | 0.0/0.0 | 1.4/87 | 15 |
| nlm | 12.00! | 0.10 | 0.10 | 0.10 | 0.10 | 0.10 | 0.29 | 0.0/0.0 | 3.5/204 | 16 |

Candidates: te tone equalizer (guided filter, log luminance); llf local Laplacian (Aubry 2014); mod measured model on an edge-aware guide; det detail layer of the edge-aware guide; wav a trous wavelet shrinkage, local noise level; nlm non-local means, 3x3 patch, 11x11 window. strength: the calibrated parameter, '!' when the target was not reached. halo o/u %: overshoot/undershoot at the slanted 60/190 edge in % of its contrast; width px: farthest distance with at least 1 % deviation. codes/step: distinct codes and largest step on the full ramp. noise x: luminance noise after/before on the sigma 10 patch. hue max: largest Oklab hue change on the colour patches in degrees. clip %: pixels newly at 0 or 255. dist: luminance code difference to the phone result below the top strip. ms: GPU time for 12 MP on this machine. T1/T2: T-ART-1 and T-ART-2 passed (+) or not (-).

## Preview and export

Preview (2048 px, from the Lanczos-resized input) against the export (12 MP result resized the same way), at
the strongest values; luminance code difference, mean and 99th percentile:

| Candidate | Shadows +100 | Brilliance +100 | Brilliance -100 | Definition 100 | Noise 100 |
| --- | --- | --- | --- | --- | --- |
| `te` | 0.34 / 8 | 0.45 / 10 | 0.55 / 12 | | |
| `mod` | 0.30 / 7 | 0.35 / 8 | 0.45 / 12 | | |
| `det` | | | | 0.33 / 6 | |
| `llf` | 1.00 / 6 | 0.63 / 4 | 0.81 / 5 | 0.95 / 5 | |
| `wav` | | | | | 1.06 / 14 |
| `nlm` | | | | | 2.62 / 32 |

The three guide candidates look the same in preview and export. The local Laplacian differs by about 1
code, from the pyramid depth. The noise candidates differ because the noise of a downscaled image is not the
noise of the original: the strength has to refer to the export resolution.

## Limits

- One synthetic image. Its flat patches next to large flat areas are not photos; strengths calibrated on
  them need a check on photos (own photos, outside the repository).
- Colour: the candidates scale linear RGB by the luminance ratio and fit the gamut towards grey. The hue
  change on the colour patches is 12 to 13 degrees for Shadows +100 and Brilliance, the phone's 9 to 10.
- Noise: the test noise is white Gaussian with equal strength everywhere; the local noise level estimator is
  not tested on photographic noise.
