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
judged by its maximum, Saturation − by the colour maximum, Vibrance by the colour median.
`--check` exits 1 when a judged slider is above its target. Output of 2026-12-01 (Mesa llvmpipe),
worst case per slider and sign, then every edit:

```text
14 of 14 judged sliders within target, 48 edits rendered
slider   grey max grey mean colour max colour mean              target  verdict
EXP+         0.98      0.32       8.75        0.61        grey_max 2.0  ok
EXP-         0.55      0.24       7.07        0.72        grey_max 2.0  ok
BLK+         0.59      0.21       6.32        0.73        grey_max 1.5  ok
BLK-         0.57      0.26       3.03        0.56        grey_max 1.5  ok
BRT+         0.92      0.36      67.94        8.92        grey_max 1.9  ok
BRT-         0.99      0.17      69.05       12.60        grey_max 1.5  ok
CON+         0.55      0.21     111.19       14.79        grey_max 1.6  ok
CON-         0.59      0.27      75.04       14.13        grey_max 1.6  ok
HIG+         1.00      0.15      21.78        1.61        grey_max 1.5  ok
HIG-         0.43      0.12      27.32        3.79        grey_max 1.5  ok
SHA+        55.98     22.00      46.81       14.35                   -  provisional (Shadows +: local)
SHA-         0.54      0.12      12.05        1.10        grey_max 1.5  ok
SAT+         0.04      0.01     122.40       19.61                   -  provisional (Saturation +)
SAT-         0.04      0.01       1.93        0.48      colour_max 2.9  ok
VIB+         0.04      0.01      37.04        4.67   colour_median 3.0  ok
VIB-         0.04      0.01      28.51        2.65   colour_median 3.0  ok
WRM+         0.17      0.06     143.80       23.43                   -  provisional (Warmth)
WRM-         0.23      0.07     136.53       22.09                   -  provisional (Warmth)
TNT+         0.48      0.21     107.78       14.68                   -  provisional (Tint)
TNT-         0.49      0.20     115.97       17.53                   -  provisional (Tint)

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
A15   SHA +50                     15.85      6.30      11.90        4.11
A16   SHA +100                    55.98     22.00      46.81       14.35
A17   CON -100                     0.59      0.27      75.04       14.13
A18   CON -50                      0.51      0.20      40.77        7.94
A19   CON +50                      0.55      0.21      53.72        7.78
A20   CON +100                     0.52      0.16     111.19       14.79
A21   BRT -100                     0.99      0.14      69.05       12.60
A22   BRT -50                      0.49      0.17      64.01       11.37
A23   BRT +50                      0.92      0.32      42.80        5.47
A24   BRT +100                     0.86      0.36      67.94        8.92
A25   BLK -100                     0.51      0.26       2.78        0.53
A26   BLK -50                      0.57      0.25       3.03        0.56
A27   BLK +50                      0.59      0.21       6.32        0.73
A28   BLK +100                     0.53      0.20       4.20        0.60
A29   SAT -100                     0.04      0.01       0.50        0.25
A30   SAT -50                      0.04      0.01       1.93        0.48
A31   SAT +50                      0.04      0.01     122.40       19.61
A32   SAT +100                     0.04      0.01      94.56       13.95
A33   VIB -100                     0.04      0.01      28.51        2.65
A34   VIB -50                      0.04      0.01      20.45        1.70
A35   VIB +50                      0.04      0.01      37.04        3.70
A36   VIB +100                     0.04      0.01      28.18        4.67
A37   WRM -100                     0.23      0.07     136.53       22.09
A38   WRM -50                      0.16      0.04     106.40       12.86
A39   WRM +50                      0.17      0.04     103.71       13.09
A40   WRM +100                     0.16      0.06     143.80       23.43
A41   TNT -100                     0.49      0.20     115.97       17.53
A42   TNT -50                      0.04      0.01      87.54        9.95
A43   TNT +50                      0.04      0.01      79.47        8.99
A44   TNT +100                     0.48      0.21     107.78       14.68
B01   EXP +50 + CON +50            0.69      0.21      62.64        7.53
B02   CON +50 + EXP +50            0.74      0.23      62.64        7.57
B03   EXP +50 + BLK +50            2.99      0.82      11.05        1.51
B04   BRT +50 + CON +50            1.20      0.33      68.50        9.74
B05   CON +50 + SAT +50            0.56      0.22     170.50       25.10
B06   WRM +50 + SAT +50            0.15      0.07     124.60       19.36
B07   SAT +50 + VIB +50            0.04      0.01     101.24       17.28
B08   EXP +50 + WRM +50            0.83      0.24      98.09       12.12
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
| Brightness −100, +100 | 231, 255 (221, 236) | 2, 2 (2, 3) | 224, 4 |
| Contrast −100 | 223 (213) | 6 (8) | floor 213, gap 8 |
| Contrast +100 | 247 (230) | 2 (2) | 224, 4 |
| Highlights −100, +100 | 238, 235 (248, 231) | 2, 1 (2, 2) | 224, 4 |
| Shadows −100, +100 | 235, 256 (227, 240) | 4, 1 (4, 4) | 224, 4 |
| Saturation, Vibrance, Warmth, Tint, ±100 | 256 (255 to 256) | 1 (1) | 224, 4 |

The iPhone's counts include the noise of its JPEG output; ours come from exact 8-bit input.

## Mapping check

`bench/referenz/mapping-check.json` holds the uniforms of 73 slider sets as `slidermap.py`
computes them (`referenz.py generate` writes it). `SliderMappingTest.kt` and
`bench/tests/test_slidermap.py` compare the Kotlin and the Python mapping with it.
