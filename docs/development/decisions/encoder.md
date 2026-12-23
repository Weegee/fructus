# Encoder decision (M4)

Status 2026-11-30: **provisional**. jpegli for JPEG, libwebp for WebP, the platform for PNG.
"Optimal" JPEG is jpegli quality 97, 4:4:4, progressive. Final once own photos, the visual
check and the encode times on the test device (Pixel 8 Pro) are in (see "Open").

## Result

| Format | Encoder | Why |
| --- | --- | --- |
| JPEG | jpegli (google/jpegli c7d342c, BSD-3) | builds with NDK 30 for arm64; 4:4:4 and progressive selectable; slightly better than libjpeg-turbo at equal size |
| WebP | libwebp 1.6.0 (BSD-3) | the platform encoder offers no method, Sharp YUV or "exact" |
| PNG | platform (`Bitmap.compress`) | lossless, no native code; embeds the colour space itself |

## Measured

On the build machine with `make bench` (evidence: [encoder-measurement.md](encoder-measurement.md)):

- **NDK build of jpegli works** (10.4-9, build part): static library for arm64-v8a, API 37,
  together with highway, skcms and the libjpeg-turbo headers of the same commit.
- **Optimal level:** jpegli 4:4:4 needs quality 97 for SSIMULACRA2 90 on at least 90 % of the
  images (26 of 28); at 96 the median is 90.2, but only 17 of 28 reach it. Median 3.7 bit per
  pixel at quality 97.
- **jpegli against libjpeg-turbo** at equal file size, median SSIMULACRA2 difference: 4:4:4
  +1.21 over all qualities, +0.79 from quality 88; 4:2:0 +2.55 over all, +1.14 from 88.
  The plan's rule (at least 2 points) is met only for 4:2:0 over the whole range, which is the
  range of "Smaller".
- **Encode time on the build machine:** jpegli 4:4:4 28 ms per megapixel, libjpeg-turbo 4:4:4 27 ms; not
  the 2- to 8-fold slowdown a third-party test reported.
- **Encode times on the test device** (10.4-9, time part; device test `encodeTimesOn12Megapixels`,
  12 MP noise pattern, median of three, 2026-11-30): jpegli quality 97 4:4:4 1.5 s, quality 75
  4:2:0 0.36 s, platform JPEG quality 95 0.25 s; libwebp lossy 1.9 s, lossless 6.4 s; platform
  WebP lossless 2.4 s, PNG 2.1 s. Debug builds compile the codecs with `-O2` since then; without
  it jpegli took 15.5 s and libwebp lossy 34 s.
  Again on 2026-12-22 (0.3.0): jpegli 1.4 s and 0.30 s, platform JPEG 0.23 s; libwebp lossy 3.3 s, lossless
  6.5 s; platform WebP lossless 2.7 s, PNG 2.1 s. Why libwebp lossy took longer than before is not known.
- **Quality search** (T-Q-2): 55 of 56 suggestions within ±3 points of the target on the whole
  image. **Size estimate** (T-Q-3): median error 5.0 % on the large images. **Repeatability**
  (T-Q-4): a second run gave the same sizes and scores for all 1456 measurements.

## Why jpegli stays despite the 2-point rule

The platform encoder, which the rule would prefer, cannot write 4:4:4 or progressive files and
therefore cannot produce "Optimal". Between the two bundled encoders, jpegli is never worse and
equally fast on the build machine. The test set is weak for this question: the Kodak images are grainy film
scans at 0.4 megapixels, no phone photos.

## Open

- Benchmark with own phone photos and screenshots (plan 9.6); the Optimal level may drop for
  denoised phone photos.
- Visual check of quality 97 against 94 and 96 by the user.
- jpegli at quality 97 takes six times as long as the platform encoder (1.5 s against 0.25 s for
  12 MP). Whether that is too slow and libjpeg-turbo takes over (R4) is the owner's decision.
