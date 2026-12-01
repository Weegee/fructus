# Encoder benchmark: measurements of 2026-11-30

`make bench` on the build machine, configuration `bench/encoder.toml`: 24 Kodak images (768 × 512) and four
synthetic images. Times are wall clock with three parallel jobs and only comparable within the run.

## Optimal level (JPEG, jpegli 4:4:4)

| Quality | Images at or above target | Median SSIMULACRA2 | Median bpp |
| --- | --- | --- | --- |
| 70 | 0/28 | 72.78 | 0.947 |
| 75 | 0/28 | 75.10 | 1.047 |
| 80 | 0/28 | 77.94 | 1.193 |
| 84 | 0/28 | 80.73 | 1.370 |
| 86 | 0/28 | 81.59 | 1.505 |
| 88 | 0/28 | 83.13 | 1.676 |
| 90 | 1/28 | 84.77 | 1.900 |
| 92 | 2/28 | 86.61 | 2.213 |
| 94 | 2/28 | 88.49 | 2.636 |
| 96 | 17/28 | 90.22 | 3.237 |
| 97 | 26/28 | 91.13 | 3.681 |
| 98 | 26/28 | 92.28 | 4.367 |
| 99 | 26/28 | 93.46 | 5.378 |

Optimal quality: **97** (lowest quality where at least 90% of the images reach SSIMULACRA2 90)

## jpegli against libjpeg-turbo at equal size

Median SSIMULACRA2 difference of jpegli at the file sizes of libjpeg-turbo:

- jpegli-444 against libjpeg-turbo-444, all qualities: **+1.21** points (364 comparisons)
- jpegli-444 against libjpeg-turbo-444, quality 88 and up: **+0.79** points (224 comparisons)
- jpegli-420 against libjpeg-turbo-420, all qualities: **+2.55** points (252 comparisons)
- jpegli-420 against libjpeg-turbo-420, quality 88 and up: **+1.14** points (84 comparisons)

- jpegli-420: median encode time 20 ms per megapixel on this machine
- jpegli-444: median encode time 28 ms per megapixel on this machine
- libjpeg-turbo-420: median encode time 8 ms per megapixel on this machine
- libjpeg-turbo-444: median encode time 27 ms per megapixel on this machine
- libwebp-lossy: median encode time 122 ms per megapixel on this machine

## Quality search and size estimate

| Image | Encoder | Target | Quality | Full score | Estimate error |
| --- | --- | --- | --- | --- | --- |
| gradient | jpegli-420 | 80 | 64 | 78.15 | 5.1% |
| gradient | jpegli-420 | 70 | 30 | 67.83 | 7.8% |
| text-light | jpegli-420 | 80 | 67 | 78.83 | 25.3% |
| text-light | jpegli-420 | 70 | 23 | 68.50 | 23.7% |
| text-dark | jpegli-420 | 80 | 73 | 75.21 | 4.1% |
| text-dark | jpegli-420 | 70 | 45 | 68.13 | 4.9% |
| texture | jpegli-420 | 80 | 70 | 80.22 | 1.6% |
| texture | jpegli-420 | 70 | 30 | 69.36 | 5.0% |
| kodim01 | jpegli-420 | 80 | 89 | 82.10 | 0.0% |
| kodim01 | jpegli-420 | 70 | 73 | 70.53 | 0.0% |
| kodim02 | jpegli-420 | 80 | 89 | 80.25 | 0.0% |
| kodim02 | jpegli-420 | 70 | 80 | 71.71 | 0.0% |
| kodim03 | jpegli-420 | 80 | 86 | 80.39 | 0.0% |
| kodim03 | jpegli-420 | 70 | 67 | 70.11 | 0.0% |
| kodim04 | jpegli-420 | 80 | 89 | 81.04 | 0.0% |
| kodim04 | jpegli-420 | 70 | 76 | 71.04 | 0.0% |
| kodim05 | jpegli-420 | 80 | 86 | 80.42 | 0.0% |
| kodim05 | jpegli-420 | 70 | 70 | 70.97 | 0.0% |
| kodim06 | jpegli-420 | 80 | 89 | 81.87 | 0.0% |
| kodim06 | jpegli-420 | 70 | 73 | 70.24 | 0.0% |
| kodim07 | jpegli-420 | 80 | 83 | 80.37 | 0.0% |
| kodim07 | jpegli-420 | 70 | 58 | 70.09 | 0.0% |
| kodim08 | jpegli-420 | 80 | 89 | 81.84 | 0.0% |
| kodim08 | jpegli-420 | 70 | 73 | 71.09 | 0.0% |
| kodim09 | jpegli-420 | 80 | 89 | 81.66 | 0.0% |
| kodim09 | jpegli-420 | 70 | 64 | 70.24 | 0.0% |
| kodim10 | jpegli-420 | 80 | 86 | 80.09 | 0.0% |
| kodim10 | jpegli-420 | 70 | 64 | 70.06 | 0.0% |
| kodim11 | jpegli-420 | 80 | 89 | 81.50 | 0.0% |
| kodim11 | jpegli-420 | 70 | 73 | 70.03 | 0.0% |
| kodim12 | jpegli-420 | 80 | 89 | 81.94 | 0.0% |
| kodim12 | jpegli-420 | 70 | 73 | 71.51 | 0.0% |
| kodim13 | jpegli-420 | 80 | 89 | 81.13 | 0.0% |
| kodim13 | jpegli-420 | 70 | 80 | 72.78 | 0.0% |
| kodim14 | jpegli-420 | 80 | 89 | 81.86 | 0.0% |
| kodim14 | jpegli-420 | 70 | 73 | 70.60 | 0.0% |
| kodim15 | jpegli-420 | 80 | 92 | 82.78 | 0.0% |
| kodim15 | jpegli-420 | 70 | 76 | 70.49 | 0.0% |
| kodim16 | jpegli-420 | 80 | 89 | 81.74 | 0.0% |
| kodim16 | jpegli-420 | 70 | 73 | 70.03 | 0.0% |
| kodim17 | jpegli-420 | 80 | 86 | 80.13 | 0.0% |
| kodim17 | jpegli-420 | 70 | 67 | 70.50 | 0.0% |
| kodim18 | jpegli-420 | 80 | 89 | 80.07 | 0.0% |
| kodim18 | jpegli-420 | 70 | 76 | 70.67 | 0.0% |
| kodim19 | jpegli-420 | 80 | 89 | 81.44 | 0.0% |
| kodim19 | jpegli-420 | 70 | 76 | 70.72 | 0.0% |
| kodim20 | jpegli-420 | 80 | 89 | 82.02 | 0.0% |
| kodim20 | jpegli-420 | 70 | 70 | 70.37 | 0.0% |
| kodim21 | jpegli-420 | 80 | 89 | 81.38 | 0.0% |
| kodim21 | jpegli-420 | 70 | 70 | 70.25 | 0.0% |
| kodim22 | jpegli-420 | 80 | 89 | 81.69 | 0.0% |
| kodim22 | jpegli-420 | 70 | 73 | 70.04 | 0.0% |
| kodim23 | jpegli-420 | 80 | 86 | 81.44 | 0.0% |
| kodim23 | jpegli-420 | 70 | 61 | 70.42 | 0.0% |
| kodim24 | jpegli-420 | 80 | 89 | 81.21 | 0.0% |
| kodim24 | jpegli-420 | 70 | 73 | 70.93 | 0.0% |

T-Q-2: 55/56 suggestions within ±3 points of the target (full image).
T-Q-3: median estimate error 5.0% over the 8 searches on images large enough for sample regions (limit 15 %); smaller images are encoded whole, so their estimate is exact.
