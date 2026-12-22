# Point sliders, colour (M3 part 3)

Status 2026-12-01: all six colour sliders use a **model from the analysis notes** (formulas for the
iPhone's behaviour, written down as words and numbers) and agree with the iPhone's patches within
about one code step on average. They replace the per-channel gains and tables of the first
version. The tone sliders are in [point-tone.md](point-tone.md).

## Result

Colour error on the 42 patches of the series, code steps; the worst series of each sign (the
four measured values per slider), the old model in brackets. Greys stay within 0.7 steps.

| Slider | Model in the shader | Colour error, mean / median / max |
| --- | --- | --- |
| Saturation − | out = m + (1 + v)·(rgb − m), m the plain mean of linear R, G, B (unchanged) | 0.48 / 0.37 / 1.9 (the same) |
| Saturation + | gain g = min(1 + 3v, 3) around the pivot grey 0.3 R + 0.5 G + 0.2 B, weighted with d (below) | 0.55 / 0.34 / 4.3 (19.6 / 6.7 / 122) |
| Vibrance | out = c + (c − m)·boost(S, a)·(1 − k), a = v | 1.06 / 0.56 / 8.6 (4.7 / 1.4 / 37) |
| Warmth | shift of I and Q in the fourth-root YIQ space, weight c^0.4 | 0.66 / 0.55 / 7.6 (23.4 / 16.0 / 144) |
| Tint | the same shift with the tint vector | 0.78 / 0.53 / 6.8 (17.5 / 9.5 / 116) |

v is the slider divided by 100. The mean error of Brightness and Contrast on colours is in
[point-tone.md](point-tone.md).

## The models

- **Warmth and Tint** (exposure pass, before Black Point and Exposure). The colour goes to the
  primaries of the model (matrix `WB_PRIMARIES` in the shader), is clamped to 0..1, raised to the
  power 0.25 and turned into YIQ with the classic NTSC matrix. With c = min(1, 2·√(I² + Q²)) the
  pair (I, Q) moves by c^0.4·(dI, dQ). Then the steps run backwards; what lay outside 0..1 is
  added back unchanged. Warmth is temp = 0.5·v, tint = 0; Tint is temp = 0, tint = v; the shift is
  dI = 0.25·(0.0385·tint + 0.9615·temp) and dQ = 0.25·(0.1923·tint − 0.1923·temp). The weight c^0.4
  is steep near grey and the model's primaries are not exactly neutral, so greys move by up to
  3.5 codes at ±100, as on the iPhone (grey error 0.3 to 0.65).
- **Saturation +.** d = (1 − 4y(1 − y))·(1 − 0.8·smoothstep(0.2, 0.4, r′ − b′)) with
  y = 0.4 R + 0.2 G + 0.1 B on the clamped colour and r′, b′ the chromaticities R/(R+G+B) and
  B/(R+G+B). The first factor switches the gain off for mid-bright colours, the second weakens it
  for skin-like hues. Above amt = 2.5 (Saturation +50) d rises by (amt − 2.5)/5, so the damping
  fades out. out = mix(c, pivot + g·(c − pivot), d).
- **Vibrance.** On the colour clamped to 0.0001..0.9999 with the mean m: saturation of a channel
  max((c − m)/(1 − m), (m − c)/m), S the largest of the three. Positive a:
  boost = 3a − (1.5a + 4.5a²)·S − (0.5a − 4.5a³)·S² + (4.5a² − 4.5a³ − a)·S³; negative a:
  boost = a·(S(S − 1) + 1). The skin weight is k = 0.15 + 0.7·clamp(4·min(R − G, 2G − B)·(1 − sat_R)/m, 0, 1)
  with the channels R, G, B (an earlier reading with the mean in place of G gave 60 steps on pure
  red). At a = 1 the boost is 3 − 6S + 4S² − S³, which is 1.07 times that of a = 0.5 at S = 0.8: colourful pixels
  barely change between +50 and +100, which is what the phone shows.

## Decisions

- **Order:** Warmth and Tint first, before Black Point and Exposure; Saturation and Vibrance
  after the tone sliders, before the final clip. Measured: Warmth before Exposure fits the pair
  (B08) at 0.62 mean and 5.7 max, Exposure first at 2.3 and 22; Warmth → Saturation (B06) 0.81 and
  Saturation → Vibrance (B07) 0.77. The place of Warmth relative to Black Point and the reverse of
  the other pairs were not measured.
- **One working space.** The models work in extended linear sRGB (values below 0 and above 1 pass
  through). A source in Display P3 is converted into it for these models and back; the clip at the
  end is to the Display P3 range in both cases. P3 sources were not measured with these sliders.
- **Plain mean for Saturation −.** The iPhone's grey for the mix is the plain mean of linear R,
  G, B, not the luminance.

## Remaining uncertainty

- The largest errors are on saturated primaries near the clip (Vibrance +50 8.6, Warmth +100 7.6,
  Brightness −50 14.6).
- Whether the ramps of Warmth and Tint run exactly 0.5·v and v: fits gave 0.496 to 0.501 and 0.99 to 1.0.
- The order of Warmth and Black Point is not measured. The series pairs each of them with Exposure
  only (B03, B08), which puts both before it and says nothing about their order; the chain runs
  Warmth first. One export settles it: the series image A39 with Warmth −100 and Black Point +100, where
  the two orders differ by 8.4 code steps on average on the 42 patches (103 at most; at +50 and +50
  it is 2.4). The script (outside the repository, run from its root) prints this table and, with
  `--export FILE --warmth -100 --black 100`, which order the export fits:
  `LIBGL_ALWAYS_SOFTWARE=1 python3 -I ~/Bilder/fructus-messreihe/auswertung/offene-punkte/warmth_black_order.py .`
- No value between the measured ones (±25, ±75) was measured.

Evidence and commands: [point-measurement.md](point-measurement.md).
