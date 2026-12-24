# Render pipeline

`core/render` turns the decoded source into the preview and the export. The shader files in
`core/render/src/main/assets/shader/` are the only source of the image maths: the app runs them
with OpenGL ES on the phone, `bench/` runs the same files with Mesa on Linux.

## How it works

- `shader/chain.json` lists the passes in order. Each pass reads the previous result with
  `texelFetch` and writes an RGBA16F target; only the last pass writes 8 bits. A pass may also name
  earlier results as further inputs (`inputs`), and `when` runs it only while its stage (`sharpness`,
  `vignette`, `noise`, `local`, `definition`, `look`, `gym`) is set: a slider at 0 skips the passes, costs no time and
  leaves the image exact.
  Every pass that writes RGBA16F rounds to the nearest half float itself (`roundToHalf`).
- The passes so far, numbered as in the processing order:

  | Step | Pass | What it does |
  | --- | --- | --- |
  | 1 | `linearize` | undoes the sRGB curve (sRGB and Display P3) |
  | 2 | `noise_*` | Noise Reduction: five-level a trous wavelet in Y'CbCr of the sRGB-encoded colours, soft threshold from the local noise level, stronger on chroma |
  | 4 | `exposure` | Warmth and Tint (shift of I and Q in a fourth-root YIQ space), then Black Point and Exposure in linear light; values outside 0 to 1 stay |
  | 6 | `local` | Shadows above 0 and Brilliance: out = m + a(m) + k(m) (in − m) on the luminance, m from the guide |
  | 8 | `tone` | Highlights, Shadows −, Brightness, Contrast, Saturation, Vibrance, then one clip per channel to the Display P3 range (also when only Exposure or Black Point is set) |
  | 10 | `look` or `gym_*` | Filter: one look (`look.frag`) or the body filter Athletic (the `gym_*` passes), blended with the unfiltered image by the strength; see below |
  | 11 | `definition` | Definition: the same shader, a = 0 and one gain on the detail, limited by a soft cap |
  | 12 | `geometry` | quarter turns, mirror, crop; exact, no resampling |
  | 13 | `sharpen_encode`, `sharpen_blur_x`, `sharpen_blur_y`, `sharpen` | Sharpness: unsharp mask on the luma of the sRGB-encoded colours, Gaussian radius 1.72 px at 4032 px on the long edge of the output, the detail cut to ±21 codes |
  | 14 | `vignette` | Vignette: a gain on linear light by the distance from the centre of the output, a circle with a cosine ramp |
  | 15 | `output` | fits colours into range at constant luminance, applies the sRGB curve, dithers by one 8-bit step |

- The local passes (steps 2, 6, 11) change the luminance by a ratio, not per channel: a gain that would push
  a channel past 1 is limited so that chromaticity and hue stay, and saturated colours no longer run to
  white or grey; the low end has a soft floor. Noise Reduction works on the signal before the exposure.
- The guide m (edge-aware mean, guided filter) is computed once per render from an analysis image: the
  source averaged to 512 px on the long edge, summed from chunks of 1024 px so the result does not depend on
  tiles or on the size of the preview. The passes under `analysis` in `chain.json` turn it into `guide_local`
  and `guide_definition` (RGBA32F); the passes of step 6 and 11 read the guide bilinearly from four `texelFetch`
  reads (`guide()` in `local.frag`).
  The analysis image and the guide passes need `EXT_color_buffer_float`.
- Auto reads the measure image (`GlesRenderer.measure`, in the bench `Renderer.measure`): the analysis image
  after `an_local_apply` and `an_tone`, read as floats with row 0 at the top. It is not cached between taps.
  Within one tap `GlesRenderer.measuring` uploads the photo once (`u_fetch` in `linearize.frag`), keeps the
  chunks in linear light up to 16 MP (96 MB of texture for 12 MP, only during the tap) and starts the second
  measure image while `AutoAdjust` still computes (`prepare`). The GL thread asks for higher clocks through a
  performance hint session. A tap may take 150 ms on a Pixel 8 Pro; with method C it takes
  87 ms in the median and about 100 ms at most (measure plus compute, ten taps on 12.5 MP, benchmark build,
  2026-12-22; `auto measure=` in `adb logcat -s FructusPerf`). Method rich, the one Auto uses since 0.6.0, takes 89 ms in the median and at most
  113 ms (24 taps, same size and build, 2026-12-23).
- The export is drawn in tiles of 2048 px. The dither depends on the position in the whole
  image, so tiles give the same bytes as one pass. The output has exactly the upright size of
  the source, or the crop size.
- Sharpness needs the neighbours of each pixel. While it is set, a tile is drawn with a margin of
  3 sigma, rounded up, plus 1 px on each side, cut at the image edge (`withMargin` in `Tiling.kt`,
  `_render_tile` in `bench/fructus_render.py`); the geometry reads the source for that larger area and
  the result is cut back to the tile. Vignette takes the size of the whole output and the position of
  the tile, so it needs no margin. Noise Reduction runs before the geometry and reads 64 px around the
  pixels the geometry samples, so with the noise stage set the source area grows by that much on every
  side (`preMargin`). Both read the size of the output after the crop: the radius of the
  blur scales with its long edge and the vignette centres on it, so the preview at 2048 px looks
  like the export.
- The preview draws the source scaled to 2048 px on the long edge in one pass.
- `shader/sliders.json` holds the scales and curve tables measured on the iPhone. `SliderMapping.kt`
  (app) and `bench/slidermap.py` (Linux) turn slider values into the uniforms of the two passes;
  `bench/reference/mapping-check.json` ties them together. A stage that is not set costs nothing, so an
  unedited image stays exact. The tables of the local sliders are in its `local` section. `shader/auto.json`
  holds the slider set and the constants of Auto: [decisions/auto.md](decisions/auto.md).
  Which model each slider uses and how well it fits: [decisions/point-tone.md](decisions/point-tone.md),
  [decisions/point-colour.md](decisions/point-colour.md) (tone and colour sliders are formulas for the iPhone's behaviour, fitted to the series, plus tables for Highlights and Shadows −), [decisions/sharpness.md](decisions/sharpness.md),
  [decisions/vignette.md](decisions/vignette.md), [decisions/shadows-brilliance.md](decisions/shadows-brilliance.md),
  [decisions/definition.md](decisions/definition.md) and [decisions/noise-reduction.md](decisions/noise-reduction.md).

- Rule for shaders: every texture is read with `texelFetch` and nearest filtering, and a value that is
  amplified later is not rounded to a half float. Hardware filtering and 16-bit storage of such a value make
  two drivers disagree by more than the precision of 16-bit floats. The guide shows why: its coefficients
  `a = var / (var + eps)` divide the float32 rounding noise of the variance (a few 1e-7, which every GPU rounds
  a little differently) by `eps` (0.0025), so `a` differs by about 2e-4 between the phone (Mali-G715) and
  Mesa. Stored as RGBA16F, that turned into whole steps of 4.9e-4 where the two roundings fall on different
  sides of a tie, and Definition
  at +100 multiplies the error of the local mean by its detail gain: the test phone was off by 3 to 4 codes
  (linear 0.004) on the cases with Shadows, Brilliance and Definition together. With an RGBA32F guide the
  same cases are off by 0 to 1 code (linear 0.0005 to 0.002), one step of a half float. Hardware bilinear
  filtering was not the cause here (replacing it changed nothing measurable), but a 32-bit float texture cannot rely on it.

## Check the shaders on Linux

`make test` renders the test images in `bench/reference/` and compares them with the stored
results: at most one 8-bit step, and at most two 16-bit float steps before the output pass.
A case in `cases.json` may name its own images, a tile size and a tolerance. Sharpness reads its
radius from the long edge of the output, so its cases run on the 2048 x 48 image `detail`, as do the cases of
the local sliders with a tile size or a turned, straightened crop; `bench/tests/test_art.py` runs the sliders at
±100 on the synthetic master image and checks banding, halo, hue and colour loss. To see the table:

```sh
python3 bench/reference.py check
```

After a deliberate change to the image maths, write new references with the software renderer
and commit them with the shader change:

```sh
LIBGL_ALWAYS_SOFTWARE=1 python3 bench/reference.py generate
```

## Compare the chain with the iPhone

`bench/measurements/compare.py` renders the originals of the slider measurements through the chain
and prints the error per slider in code steps; the command is in
[decisions/point-measurement.md](decisions/point-measurement.md). For Sharpness and Vignette
`bench/spatial_ab.py sharpness` and `vignette` do the same with the candidate `chain` (the shared
passes) next to the other candidates; the commands are in
[decisions/spatial-measurement.md](decisions/spatial-measurement.md).

## Compare the phone with Mesa

The device test renders the same images with the phone's driver and checks the export size at
12 and 50 MP. It needs the phone connected by adb and unlocked.

```sh
make probe-render
```

The row 10.4-11 in `docs/development/device-probe.md` shows the result. Each render is logged
with the tag `FructusRender` (`adb logcat -s FructusRender`).

If a case differs, `bench/trace_passes.py` finds the first pass that does: `TraceDeviceTest` (run with
`-e trace true`, see its comment) writes every pass of three local-slider cases on the phone, and
`trace_passes.py mesa` and `compare` do the same on Mesa and print the difference per pass.

## Compare candidates for the local sliders

`bench/local_ab.py` runs the candidate shaders of `bench/candidates/` for Shadows, Brilliance, Definition and
Noise Reduction on the synthetic test images of the measurement series, calibrates each to the phone result
and measures halo, banding, noise, hue, clipping, detail and GPU time. It needs the private series folder
(`manifest.json`, `images/`, `analysis/measured/`); run it without `-I`:

```sh
python3 bench/local_ab.py run --data ~/Bilder/fructus-measurements --out ~/Bilder/fructus-measurements/local-ab
python3 bench/local_ab.py confirm --data ~/Bilder/fructus-measurements --run ~/Bilder/fructus-measurements/local-ab --out ~/Bilder/fructus-measurements/visual-check-2 --key-dir ~/Temp/key-2
python3 bench/local_ab.py sheet --data ~/Bilder/fructus-measurements --run ~/Bilder/fructus-measurements/local-ab --out ~/Bilder/fructus-measurements/visual-check --key-dir ~/Bilder/fructus-measurements/key
```

`confirm` writes the blind sheets of a second round (render chain, old candidate and phone result); the label
key goes to the folder of `--key-dir`, never next to the sheets.

Results and the decisions: [decisions/](decisions/). The unit tests in `bench/tests/test_local.py`
use synthetic images only and run with `make test`.

## Filters (step 10)

The filter runs after the colour sliders (step 8) and before Definition and the geometry. Places that were
weighed: before the sliders the look would also change what the sliders read (Auto, guide, clipping), and the
sliders would act on the filtered picture, not on the photo; after the geometry the grain and the vignette
would have to follow the crop, and the body filter's guide would have to be built twice. At step 10 the look
reads the picture the sliders made, in linear light and still in the source frame (so grain and vignette scale
with the source and not with the crop), and Definition and Sharpness still see the final colours.

- Each filter is one file `shader/looks/KEY.json` (`id`, `number` for the order of the strip, the parameters), read
  by `FilterCatalog.kt` and `bench/filtermap.py`; `bench/reference/filter-check.json` ties the two together. The
  keys in order: athletic, bright, strong, sunny, cold, moody, analog, matte, airy, rosy, gritty, nostalgic, retro,
  classic, dark.
- A filter file may also hold a block `model`: slider values computed for each photo, in the form of the block `rich`
  or, with `"method": "c"`, the block `c` of `auto.json`, with the features named in `features.names` (default: the three L* percentiles; `FilterModel.kt`,
  `automap.filter_values`;
  `bench/reference/KEY-check.json` ties the two together). The app measures the photo without any edit once, when
  first needed, and renders preview, strip tile and export with these values, scaled by the strength, in the place of the values
  Auto set; what the person moved by hand stays on top (`withFilterValues` in `RenderMapping.kt`). The renderer itself does not know the block. Athletic and Bright have one (`FilterKeys.COMPUTED`). Bright, `"kind": "model"`, is nothing else: it has no pass of
  its own. The measurement for Athletic took 82 ms on a
  Pixel 8 Pro, and 267 ms right after a cold start while the strip was drawn (12 MP, 2026-12-23, `filter values=` in `adb logcat -s FructusPerf`).
- A look is one pass (`look.frag`: channel mixer, tone curve in Oklab, chroma and hue per sector, white balance,
  split toning, grain, fade, vignette). The strength is the blend `u_blend` with the unfiltered image. Athletic
  runs the passes `gym_noise_*` (luma denoise), `gym_local` (the shader of step 6 with the guide `guide_gym`),
  `gym_sharpen` (the sharpen passes with a threshold) and `gym_finish` (skin, split toning, vignette; all three at
  neutral values since 2026-12-23); the strength scales every amount.
- No filter, an unknown key and strength 0 skip the passes: the image stays exact. Athletic reads around each pixel,
  so with it set the source area grows by the noise margin plus 3 sigma of its sharpening plus 1 px (`preMargin`).
- Keep the uniform names of the filter shaders apart from the common ones: `gym_finish.frag` once declared
  `u_chroma` as a float, the name of the tone curve array. Mesa accepted the upload, the phone's driver answered
  `GL_INVALID_OPERATION`; the uniform is now `u_chromaGain`, and `GlesRenderer.uniform` names the uniform that fails.

## Compare the filter looks

`bench/filter_ab.py` runs the filter looks (`shader/looks/`) and the
body filter Athletic with Mesa, fits looks to their targets, times them and writes example sheets for the
pick. The photos for the sheets are public images outside the repository.

```sh
python3 bench/filter_ab.py sheet --photos ~/Bilder/fructus-filter/images --out ~/Bilder/fructus-filter/sheets
```

Results and the draft decision: [decisions/filters.md](decisions/filters.md). The unit tests are in
`bench/tests/test_filter.py` and run with `make test`.

## Live preview and frame rate

The editor preview comes from `GlesRenderer.renderLive`, not from `renderPreview`. The export path is untouched:
it runs with the cache off, and `u_premul` is 0 on every export pass.

- One tile, one readback. The result goes through `glReadPixels` into a reused direct buffer and
  `copyPixelsFromBuffer` into one of 4 ring bitmaps; there is no per-pixel loop. The output shader premultiplies
  (`u_premul`), so the CPU does not.
- Pass cache (`PassCache.kt`). Each pass has a key from its inputs' keys, the size and its uniform values (found
  by running the uniform setup dry). `planChain` goes backwards from the output: a pass is drawn only when its result
  is needed and not kept, so a late slider (Vignette) draws few passes, an early one (Exposure) more, and nothing
  before a kept result is drawn at all. The guide image and the analysis passes are cached the same way, and so
  are the pieces of the source the analysis reads (`an:src:*`), so a step of Exposure, Warmth, Tint or Black Point
  with Shadows, Brilliance or Definition set uploads no source pixels again. The key logic (`passSeed`, `regionKey`,
  `accumulatorKey`, `reuseOrDraw` in `PassCache.kt`) and `planChain` have JVM tests.
- What stays in the cache. One pass takes 25 MB at 2048 px, Noise Reduction has 22 of them and Athletic 26, so not all
  fit. First come the steady results: what the passes that changed since the last render read from passes that did
  not. With them the next step of the same slider draws only the changed passes. Then come the ends of the long
  stages (`STAGE_ENDS`), so that another slider does not start from the source; they make room when a steady result
  needs it. Any other result only fills room that is free. A step never draws more passes than in 0.6.0 (52 cases
  counted, 2026-12-24); the first step after a change of slider may draw up to 6 more.
- Memory of the cache: 200 MB for pass results, and a pool of at most 96 MB of freed textures waiting for the next
  render. Four kinds of entry stay past the 200 MB because every later render needs them: the source texture, the
  summed analysis image and the uploaded analysis pieces (forced entries, about 4 MB per 1024 px piece, so at most
  16 MB for a 2048 px preview). The GPU memory of the live preview can therefore be a little over 300 MB.
  `releasePreviewCaches()` empties it (before an export, on low memory).
- A render that fails frees the textures it made (`TextureScope`); the live cache is dropped as well.
- Zero-copy path (`renderLiveSurface`, `PreviewSurface.kt`). The editor shows a texture view (Compose
  `AndroidEmbeddedExternalSurface`, so zoom, pan and Compare are layer transforms) of the size of the picture. The
  renderer makes a window surface of it with the context's own EGL configuration (RGBA 8888, pbuffer and window
  bit), draws the finished 8-bit texture upside down with `blit.frag` and swaps: no `glReadPixels`, no bitmap, no
  12 MB upload per update. Only sRGB pictures take this path (a window surface carries no colour profile); any
  other source, a failed attach or a lost surface falls back to the bitmap path, and the reason goes to
  `FructusPerf` ("surface path off, using bitmaps: ..."). The crop area and Compare keep using bitmaps.
  Debug switch: `adb shell am start -n de.wg.fructus/.MainActivity --es preview_path surface|bitmap|auto`
  (debuggable builds only; the default is auto: surface, bitmap as fallback).
- The window comes first. The window draws the preview surface as a texture and would wait in its own frame for
  the GPU work behind a new picture, so a picture goes to the surface only when the GPU has finished it (`glFinish`
  before the swap). The render context asks for low priority (`EGL_IMG_context_priority`), so the frame of the
  window goes first when both have work for the GPU.
- Draft renders. While a slider is dragged (the edit runs ahead of the undo history) the view model renders with
  `draft = true`: the guides of the local sliders may then be up to 300 ms old (`GUIDE_REFRESH_MS`; a refresh
  draws 20 passes instead of 5, so it is a late frame), so a step of
  Exposure, Black Point, Warmth or Tint with Shadows, Brilliance or Definition set draws 5 passes instead of 20.
  The release commits and renders once more without `draft`: the picture that stays is exact.
- Turn and mirror: the screen draws the preview it has, turned to the new orientation on the GPU (`graphicsLayer`
  spin or flip, 220 ms), and swaps in the new render when it arrives. In the crop area that render waits 260 ms
  (`CROP_TURN_RENDER_DELAY_MS`), until the spin has ended. `Orientation.kt` holds the maths.
- Crop view: the canvas draws lines and rectangles only (the GPU draws them directly; a stroked path of the frame's
  size is rasterised on the CPU for every frame that changes it). A drag is read only where the canvas, the angle
  and the ruler are drawn, so a step composes and lays out nothing; the ruler's scale is one layer that a drag
  shifts. Accessibility services read the angle at rest, the committed one.
- Frame rate: `HighFrameRate` asks for `REQUESTED_FRAME_RATE_CATEGORY_HIGH`. Nothing else sets a rate.
- Measure on the phone: `adb logcat -s FructusPerf` prints per update `render`, `copy`, passes drawn and cached and the
  latency to the new preview, and once a second the frame count, median, p90 and janky frames. In a release build
  the timing lines appear only after `adb shell setprop log.tag.FructusPerf DEBUG` and a restart of the app; without it
  only `surface path on` or `off` is logged (checked on a Pixel 8 Pro with release 20261216.01, 2026-12-22). Debug builds always
  print them.
  Device tests: `LivePreviewDeviceTest` (core/render: live equals plain preview, the surface equals the bitmap,
  export unchanged, a draft step keeps the guides, a slider after Noise Reduction or Athletic does not draw them again, median at most 33 ms on 12 MP, both paths timed) and the
  frame-time gate (`make test-frames`, see [building.md](building.md): slider drag, turns and straighten on the
  release-like build, p90 at most 8.3 ms, at most 1 % late frames).
- `bench/perf_passes.py [stage...]` times the chain pass by pass with Mesa (glFinish after each draw), to find the
  expensive passes without the phone.
