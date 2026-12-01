# Point sliders, colour (M3 part 3)

Status 2026-12-01: Saturation − and Vibrance are **decided**; Saturation +, Warmth and Tint are
**provisional** until M3b. Greys stay exact for all four. The tone sliders are in
[point-tone.md](point-tone.md).

## Result

| Slider | Model in the shader | Colour error on the 42 patches, mean / median (steps) | Target |
| --- | --- | --- | --- |
| Saturation − | out = m + (1 + v/100)·(rgb − m), m the plain mean of linear R, G, B | 0.3 to 0.5 / 0.3 to 0.4 (max 1.9) | max ≤ 2.9, met |
| Saturation + | the same with gain 1 + 1.5·v/100, limited so that no channel leaves the Display P3 range | 14 to 20 / 5.5 to 6.7 | none, provisional |
| Vibrance − | out = m + s·(rgb − m), s = 1 + (v/100)·(0.65 + 0.2·smoothstep(0.85, 1, saturation)), 80 % weaker in skin hues | 1.7 to 2.7 / 0.7 | median ≤ 3, met |
| Vibrance + | s = 1 + a·(1 − saturation)^p, a = 1.8 and p = 1 at 50, a = 4.0 and p = 1.5 at 100, 83 % weaker in skin hues | 3.7 to 4.7 / 1.1 to 1.4 | median ≤ 3, met |
| Warmth | per-channel gains from the measurement (R 0.725 to 1.199, B 1.156 to 0.804), fading out towards exact greys | 13 to 23 / 6 to 16 | none, provisional |
| Tint | the same with its own gains (R 0.84 to 1.25, B 0.87 to 1.21) | 9 to 18 / 4 to 9 | none, provisional |

The grey wedge stays within 0.5 steps in all rows. Sources in Display P3 use their own primaries and luminance weights.

## Decisions

- **Order:** Warmth and Tint, then Saturation, then Vibrance, after the tone sliders and before
  the final clip. Measured pairs: Exposure → Warmth, Contrast → Saturation, Warmth → Saturation,
  Saturation → Vibrance (B05 to B08, grey error ≤ 0.83). Their colour errors (12 to 25 steps) are of the
  size of the single errors of Saturation + and Warmth; the reverse order was not measured.
- **Mean form for Saturation and Vibrance:** the iPhone's grey is the plain mean of linear R, G,
  B, not the luminance. A mix with that mean fits Saturation − within 1.9 steps. The residual of
  Vibrance in this form is at most 0.02 linear.
- **Skin hues** are a band of angles in the plane of the linear mean opponents (smooth edges at −8
  to 12 and 30 to 55 degrees). The share of the gain left in skin was fitted at +100 and −100.
- **Warmth and Tint as gains:** a diagonal gain per channel fits as well as any matrix with
  unit row sums (tried; the matrix fit was worse in every row), so no white-balance model was
  built. The gain fades with the chroma over 0.05, which keeps near-greys close to unchanged.
- **Saturation +:** gain, kept inside the P3 range. The iPhone's gain differs per colour; it has
  no model yet.

## Remaining uncertainty

- Warmth, Tint and Saturation +: error 9 to 23 steps mean, largest on dark, saturated patches.
  The iPhone does not work with one gain per channel there. A maximum of 143 steps on one patch
  (Warmth +100) is a dark channel where a few thousandths of linear light are many code steps.
- Vibrance in the dark channels of saturated patches: up to 37 steps max, median 1.4.
- No value between the measured ones (±25, ±75) was measured.

## Open for M3b

The per-colour gain of Saturation +; a model of Warmth and Tint (the Photos filters may show it);
the order of Warmth, Tint and Saturation against Vibrance.

Evidence and commands: [point-messung.md](point-messung.md).
