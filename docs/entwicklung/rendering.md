# Render pipeline

`core/render` turns the decoded source into the preview and the export. The shader files in
`core/render/src/main/assets/shader/` are the only source of the image maths: the app runs them
with OpenGL ES on the phone, `bench/` runs the same files with Mesa on Linux.

## How it works

- `shader/chain.json` lists the passes in order. Each pass reads the previous result with
  `texelFetch` and writes an RGBA16F target; only the last pass writes 8 bits.
- The passes so far, numbered as in the processing order:

  | Step | Pass | What it does |
  | --- | --- | --- |
  | 1 | `linearize` | undoes the sRGB curve (sRGB and Display P3) |
  | 4 | `exposure` | multiplies linear light by 2^EV |
  | 8 | `contrast` | power curve around 18.45 % grey on the luminance |
  | 12 | `geometry` | quarter turns, mirror, crop; exact, no resampling |
  | 15 | `output` | fits colours into range at constant luminance, applies the sRGB curve, dithers by one 8-bit step |

- The export is drawn in tiles of 2048 px. The dither depends on the position in the whole
  image, so tiles give the same bytes as one pass. The output has exactly the upright size of
  the source, or the crop size.
- The preview draws the source scaled to 2048 px on the long edge in one pass.
- Slider values do not map to these numbers yet; that comes with the measurements of M3.

## Check the shaders on Linux

`make test` renders the test images in `bench/referenz/` and compares them with the stored
results: at most one 8-bit step, and at most two 16-bit float steps before the output pass.
To see the table:

```sh
python3 bench/referenz.py check
```

After a deliberate change to the image maths, write new references with the software renderer
and commit them with the shader change:

```sh
LIBGL_ALWAYS_SOFTWARE=1 python3 bench/referenz.py generate
```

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
body filter "Definition" with Mesa, fits looks to their targets, times them and writes example sheets for the
pick. The photos for the sheets are public images outside the repository.

```sh
python3 bench/filter_ab.py sheet --photos ~/Bilder/fructus-filter/bilder --out ~/Bilder/fructus-filter/blaetter
```

Results and the draft decision: [entscheidungen/filters.md](entscheidungen/filters.md). The unit tests are in
`bench/tests/test_filter.py` and run with `make test`.
