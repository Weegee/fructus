# Point sliders: evidence

Evidence for [point-tone.md](point-tone.md) and [point-colour.md](point-colour.md). Errors are in
8-bit sRGB code steps of the signed encoding, as `auswertung.py` measures them. The measured
side is the `messwerte.json` of `auswertung.py measure` on the 80 exports (the own-photo folder is
not read); the images and the file stay outside the repository.

## Compare the chain with the exports

```sh
LIBGL_ALWAYS_SOFTWARE=1 python3 bench/messreihe/compare.py \
    --manifest ~/Bilder/fructus-messreihe/manifest.json \
    --measurements ~/Bilder/fructus-messreihe/auswertung/messwerte/messwerte.json --details
```

The tool renders each original through `shader/chain.json` (sliders from `sliders.json`), measures
the linear result the way `auswertung.py` measures an export, and compares the wedge luminance
(grey) and the 42 colour patches (colour). Block C (Display P3 sources) is left out. Grey is
judged by its maximum, Saturation − by the colour maximum, Vibrance by the colour median; the
sliders with a formula for their colours (Brightness, Contrast, Warmth, Tint, Saturation, Vibrance)
also by the mean colour error (at most 1.5). `--check` exits 1 when a judged slider is above its
target. Output of 2026-12-01 (Mesa llvmpipe, models from the analysis notes), worst case per
slider and sign, then every edit; Shadows + is local and not judged:

```text
19 of 19 judged sliders within target, 48 edits rendered
slider   grey max grey mean colour max colour mean                              target  verdict
EXP+         0.98      0.32       8.75        0.61                        grey_max 2.0  ok
EXP-         0.55      0.24       7.07        0.72                        grey_max 2.0  ok
BLK+         0.59      0.21       6.32        0.73                        grey_max 1.5  ok
BLK-         0.57      0.26       3.03        0.56                        grey_max 1.5  ok
BRT+         0.64      0.26       8.70        0.65       grey_max 1.5, colour_mean 1.5  ok
BRT-         0.55      0.23      14.58        0.80       grey_max 1.5, colour_mean 1.5  ok
CON+         0.55      0.21       5.20        0.63       grey_max 1.6, colour_mean 1.5  ok
CON-         0.59      0.27      12.50        0.95       grey_max 1.6, colour_mean 1.5  ok
HIG+         1.00      0.15      21.78        1.61                        grey_max 1.5  ok
HIG-         0.43      0.12      27.32        3.79                        grey_max 1.5  ok
SHA+        20.23      7.18      43.05        8.70                                   -  provisional (Shadows +: local, other builder)
SHA-         0.54      0.12      12.05        1.10                        grey_max 1.5  ok
SAT+         0.04      0.01       4.28        0.55                     colour_mean 1.5  ok
SAT-         0.04      0.01       1.93        0.48                      colour_max 2.9  ok
VIB+         0.04      0.01       8.62        1.06  colour_median 3.0, colour_mean 1.5  ok
VIB-         0.04      0.01       2.08        0.52  colour_median 3.0, colour_mean 1.5  ok
WRM+         0.27      0.04       7.57        0.66       grey_max 1.5, colour_mean 1.5  ok
WRM-         0.30      0.04       2.72        0.63       grey_max 1.5, colour_mean 1.5  ok
TNT+         0.65      0.13       2.44        0.60       grey_max 1.5, colour_mean 1.5  ok
TNT-         0.38      0.13       6.81        0.78       grey_max 1.5, colour_mean 1.5  ok

edit  sliders                  grey max grey mean colour max colour mean
A01   EXP -100                     0.52      0.24       4.17        0.70
A02   EXP -50                      0.55      0.24       7.07        0.72
A03   EXP +50                      0.98      0.32       8.75        0.61
A04   EXP +100                     0.72      0.14       2.11        0.46
A09   HIG -100                     0.40      0.12      27.32        3.79
A10   HIG -50                      0.43      0.10       7.32        1.03
A11   HIG +50                      1.00      0.15      21.78        1.61
A12   HIG +100                     0.53      0.09       2.35        0.54
A13   SHA -100                     0.54      0.09      12.05        1.10
A14   SHA -50                      0.42      0.12      11.29        0.98
A15   SHA +50                      5.68      2.23      30.19        3.00
A16   SHA +100                    20.23      7.18      43.05        8.70
A17   CON -100                     0.59      0.27      12.50        0.88
A18   CON -50                      0.51      0.20      10.16        0.95
A19   CON +50                      0.55      0.21       3.90        0.63
A20   CON +100                     0.52      0.16       5.20        0.55
A21   BRT -100                     0.48      0.18       5.20        0.58
A22   BRT -50                      0.55      0.23      14.58        0.80
A23   BRT +50                      0.64      0.25       8.70        0.65
A24   BRT +100                     0.55      0.26       3.78        0.56
A25   BLK -100                     0.51      0.26       2.78        0.53
A26   BLK -50                      0.57      0.25       3.03        0.56
A27   BLK +50                      0.59      0.21       6.32        0.73
A28   BLK +100                     0.53      0.20       4.20        0.60
A29   SAT -100                     0.04      0.01       0.50        0.25
A30   SAT -50                      0.04      0.01       1.93        0.48
A31   SAT +50                      0.04      0.01       4.28        0.55
A32   SAT +100                     0.04      0.01       2.72        0.43
A33   VIB -100                     0.04      0.01       1.65        0.50
A34   VIB -50                      0.04      0.01       2.08        0.52
A35   VIB +50                      0.04      0.01       8.62        1.06
A36   VIB +100                     0.04      0.01       7.44        0.96
A37   WRM -100                     0.30      0.03       2.18        0.60
A38   WRM -50                      0.30      0.04       2.72        0.63
A39   WRM +50                      0.22      0.04       3.77        0.64
A40   WRM +100                     0.27      0.04       7.57        0.66
A41   TNT -100                     0.38      0.13       3.55        0.67
A42   TNT -50                      0.21      0.12       6.81        0.78
A43   TNT +50                      0.37      0.12       2.44        0.60
A44   TNT +100                     0.65      0.13       1.84        0.55
B01   EXP +50 + CON +50            0.69      0.21       5.31        0.57
B02   CON +50 + EXP +50            0.74      0.23       5.31        0.56
B03   EXP +50 + BLK +50            2.99      0.82      11.12        1.51
B04   BRT +50 + CON +50            0.59      0.23       4.49        0.68
B05   CON +50 + SAT +50            0.56      0.22       3.21        0.51
B06   WRM +50 + SAT +50            0.29      0.04       5.11        0.81
B07   SAT +50 + VIB +50            0.04      0.01      10.40        0.77
B08   EXP +50 + WRM +50            0.78      0.22       5.75        0.62
```

The large colour maxima are single dark channels of saturated patches: a difference of a few
thousandths of linear light is many code steps near black.

## T-ART-1: banding on a ramp

`bench/tests/test_point_sliders.py` renders a grey ramp of 2048 px (8 px per code) with the
dither of the app and counts the distinct green codes and the largest gap between neighbouring
codes. Required: at least 224 codes and a gap of at most 4, except where the iPhone itself does
not reach it (`ramp_full` in messwerte.json). Result of 2026-12-01, ours with the iPhone in
brackets:

| Slider, value | Codes | Largest gap | Requirement |
| --- | --- | --- | --- |
| Exposure −100 | 138 (138) | 1 (1) | floor 138, gap 1 |
| Exposure +100 | 232 (211) | 4 (7) | floor 211, gap 7 |
| Black Point −100 | 195 (194) | 1 (1) | floor 194, gap 1 |
| Black Point +100 | 236 (229) | 4 (4) | 224, 4 |
| Brightness −100, +100 | 246, 256 (221, 236) | 2, 1 (2, 3) | 224, 4 |
| Contrast −100 | 223 (213) | 6 (8) | floor 213, gap 8 |
| Contrast +100 | 247 (230) | 2 (2) | 224, 4 |
| Highlights −100, +100 | 238, 235 (248, 231) | 2, 1 (2, 2) | 224, 4 |
| Shadows −100, +100 | 235, 248 (227, 240) | 4, 2 (4, 4) | 224, 4 |
| Saturation, Vibrance, Warmth, Tint, ±100 | 255 to 256 (255 to 256) | 1 (1) | 224, 4 |

The iPhone's counts include the noise of its JPEG output; ours come from exact 8-bit input.

## Mapping check

`bench/referenz/mapping-check.json` holds the uniforms of 110 slider sets as `slidermap.py`
computes them (`referenz.py generate` writes it). `SliderMappingTest.kt` and
`bench/tests/test_slidermap.py` compare the Kotlin and the Python mapping with it.
