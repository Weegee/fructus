# Render pipeline

`core/render` turns the decoded source into the preview and the export. The shader files in
`core/render/src/main/assets/shader/` are the only source of the image maths: the app runs them
with OpenGL ES on the phone, `bench/` runs the same files with Mesa on Linux.

## How it works

- `shader/chain.json` lists the passes in order. Each pass reads the previous result with
  `texelFetch` and writes an RGBA16F target; only the last pass writes 8 bits. A pass may also name
  earlier results as further inputs (`inputs`), and `when` runs it only while its stage (`sharpness`,
  `vignette`) is set: a slider at 0 skips the passes, costs no time and leaves the image exact.
  Every pass that writes RGBA16F rounds to the nearest half float itself (`roundToHalf`).
- The passes so far, numbered as in the processing order:

  | Step | Pass | What it does |
  | --- | --- | --- |
  | 1 | `linearize` | undoes the sRGB curve (sRGB and Display P3) |
  | 4 | `exposure` | Black Point and Exposure in linear light, then a clip per channel to the Display P3 range |
  | 8 | `tone` | Highlights, Shadows −, Brightness, Contrast, Warmth, Tint, Saturation, Vibrance, then the same clip |
  | 12 | `geometry` | quarter turns, mirror, crop; exact, no resampling |
  | 13 | `sharpen_encode`, `sharpen_blur_x`, `sharpen_blur_y`, `sharpen` | Sharpness: unsharp mask on the luma of the sRGB-encoded colours, Gaussian radius 1.72 px at 4032 px on the long edge of the output, the detail cut to ±21 codes |
  | 14 | `vignette` | Vignette: a gain on linear light by the distance from the centre of the output, a circle with a cosine ramp |
  | 15 | `output` | fits colours into range at constant luminance, applies the sRGB curve, dithers by one 8-bit step |

- The export is drawn in tiles of 2048 px. The dither depends on the position in the whole
  image, so tiles give the same bytes as one pass. The output has exactly the upright size of
  the source, or the crop size.
- Sharpness needs the neighbours of each pixel. While it is set, a tile is drawn with a margin of
  3 sigma, rounded up, plus 1 px on each side, cut at the image edge (`withMargin` in `Tiling.kt`,
  `_render_tile` in `bench/fructus_render.py`); the geometry reads the source for that larger area and
  the result is cut back to the tile. Vignette takes the size of the whole output and the position of
  the tile, so it needs no margin. Both read the size of the output after the crop: the radius of the
  blur scales with its long edge and the vignette centres on it, so the preview at 2048 px looks
  like the export.
- The preview draws the source scaled to 2048 px on the long edge in one pass.
- `shader/sliders.json` holds the scales and curve tables measured on the iPhone. `SliderMapping.kt`
  (app) and `bench/slidermap.py` (Linux) turn slider values into the uniforms of the two passes;
  `bench/referenz/mapping-check.json` ties them together. A stage that is not set costs nothing, so an
  unedited image stays exact. Step 6 is free for the local sliders (Shadows +, Brilliance) and the
  slot for Noise Reduction stays free.
  Which model each slider uses and how well it fits: [entscheidungen/point-tone.md](entscheidungen/point-tone.md),
  [entscheidungen/point-colour.md](entscheidungen/point-colour.md), [entscheidungen/sharpness.md](entscheidungen/sharpness.md)
  and [entscheidungen/vignette.md](entscheidungen/vignette.md).

## Check the shaders on Linux

`make test` renders the test images in `bench/referenz/` and compares them with the stored
results: at most one 8-bit step, and at most two 16-bit float steps before the output pass.
A case in `cases.json` may name its own images, a tile size and a tolerance. Sharpness reads its
radius from the long edge of the output, so its cases run on the 2048 x 48 image `detail`. To see the table:

```sh
python3 bench/referenz.py check
```

After a deliberate change to the image maths, write new references with the software renderer
and commit them with the shader change:

```sh
LIBGL_ALWAYS_SOFTWARE=1 python3 bench/referenz.py generate
```

## Compare the chain with the iPhone

`bench/messreihe/compare.py` renders the originals of the slider measurements through the chain
and prints the error per slider in code steps; the command is in
[entscheidungen/point-messung.md](entscheidungen/point-messung.md). For Sharpness and Vignette
`bench/spatial_ab.py sharpness` and `vignette` do the same with the candidate `chain` (the shared
passes) next to the other candidates; the commands are in
[entscheidungen/spatial-messung.md](entscheidungen/spatial-messung.md).

## Compare the phone with Mesa

The device test renders the same images with the phone's driver and checks the export size at
12 and 50 MP. It needs the phone connected by adb and unlocked.

```sh
make probe-render
```

The row 10.4-11 in `docs/entwicklung/device-probe.md` shows the result. Each render is logged
with the tag `FructusRender` (`adb logcat -s FructusRender`).

## Compare candidates for the local sliders

`bench/lokal_ab.py` runs the candidate shaders of `bench/kandidaten/` for Shadows, Brilliance, Definition and
Noise Reduction on the synthetic test images of the measurement series, calibrates each to the phone result
and measures halo, banding, noise, hue, clipping, detail and GPU time. It needs the private series folder
(`manifest.json`, `images/`, `auswertung/messwerte/`); run it without `-I`:

```sh
python3 bench/lokal_ab.py run --data ~/Bilder/fructus-messreihe --out ~/Bilder/fructus-messreihe/lokal-ab
python3 bench/lokal_ab.py sheet --data ~/Bilder/fructus-messreihe --run ~/Bilder/fructus-messreihe/lokal-ab --out ~/Bilder/fructus-messreihe/sichtpruefung
```

Results and the draft decisions: [entscheidungen/](entscheidungen/). The unit tests in `bench/tests/test_lokal.py`
use synthetic images only and run with `make test`.

## Compare the filter looks

`bench/filter_ab.py` runs the filter looks (`bench/filter/look.frag`, one JSON of parameters per look) and the
body filter "Gym" with Mesa, fits looks to their targets, times them and writes example sheets for the
pick. The photos for the sheets are public images outside the repository.

```sh
python3 bench/filter_ab.py sheet --photos ~/Bilder/fructus-filter/bilder --out ~/Bilder/fructus-filter/blaetter
```

Results and the draft decision: [entscheidungen/filters.md](entscheidungen/filters.md). The unit tests are in
`bench/tests/test_filter.py` and run with `make test`.
