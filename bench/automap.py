#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Auto: slider values from the measure image; the Python reference of the Auto adjustment of the app.

Reads core/render/src/main/assets/shader/auto.json, the file the app reads as well. `compute` takes a function
`measure(sliders) -> (h, w, 4) float32` (the measure image of `Renderer.measure`: the analysis image after the
local and tone passes, linear) and returns absolute values for the sliders of `cfg["sliders"]` (the set W).
The measure image is taken with every slider of W at 0 and every other slider as the person set it, so a
second Auto in a row gives the same values.

Method "a" computes every value in one pass from statistics of that one image. The rules below are written so
that the app can repeat them exactly: float64, percentiles with linear interpolation (numpy.percentile),
rounding as floor(x + 0.5), block means with a whole factor.

Method "c" multiplies one recipe of slider values, fitted to iPhone results by `auto_fit.py recipe`, by two
strengths per photo, one for light and one for colour. Two linear models read the strengths from L* percentiles
and the mean chroma of the measure image; the block "c" of auto.json holds all of its numbers.

Method "rich", the one the app's Auto uses, has a linear model per slider on the same L* percentiles, fitted to
the owner's own edits; the block "rich" holds its numbers. A filter may carry a block of such a
form, named "model", in its file under shader/looks: its sliders are computed by the same rules (`filter_values`),
with the features it names. The filter Bright carries a copy of the block "c".
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path
from typing import Callable

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

AUTO_PATH = HERE.parent / "core" / "render" / "src" / "main" / "assets" / "shader" / "auto.json"
PROG = "automap.py"
LUMA = {"srgb": (0.2126, 0.7152, 0.0722), "p3": (0.2290, 0.6917, 0.0793)}  # as fructus_render.LUMA
RANGES = {k: (-100, 100) for k in ("exposure", "brilliance", "highlights", "shadows", "contrast", "brightness",
                                   "black_point", "saturation", "vibrance", "warmth", "tint")}
NEVER = ("sharpness", "clarity", "definition", "noise", "vignette")  # Auto leaves these alone
SHADOW_EDGE = 128  # long edge of the image the exposure fusion of the Shadows rule works on
CAL_VALUES = tuple(range(0, 101, 10))
WB_EDGE = 128  # long edge of the image the white balance is estimated on
WB_STEPS = 6  # Newton steps of wb_sliders

# Same numbers as exposure.frag (Warmth and Tint) and sliders.json "colourShift"; see wb_sliders.
WB_PRIMARIES = np.array([[0.61543, 0.36748, 0.01696], [0.11483, 0.79794, 0.08778], [0.01154, 0.06408, 0.92441]])
YIQ = np.array([[0.299, 0.587, 0.114], [0.5957, -0.2745, -0.3213], [0.2115, -0.5226, 0.3111]])
P3_TO_SRGB = np.array([[1.224940176, -0.224940176, 0.0], [-0.042056955, 1.042056955, 0.0],
                       [-0.019637555, -0.078636046, 1.0982736]])

Measure = Callable[[dict], np.ndarray]


def load(path: Path = AUTO_PATH) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


# -- shared rules: the app repeats them exactly ----------------------------------------------------

def rnd(x: float) -> int:
    """Rounding of every Auto value: floor(x + 0.5), the same in Kotlin."""
    return int(math.floor(x + 0.5))


def clamp(x: float, lo: float, hi: float) -> float:
    return lo if x < lo else hi if x > hi else x


def percentile(values: np.ndarray, q: float) -> float:
    """Percentile with linear interpolation between the sorted neighbours (numpy.percentile, method "linear")."""
    return float(np.percentile(np.asarray(values, np.float64).ravel(), q))


def block_mean(img: np.ndarray, edge: int) -> np.ndarray:
    """Mean over f x f blocks, f = ceil(long edge / edge); blocks at the right and bottom edge average only the
    pixels that exist."""
    h, w = img.shape[:2]
    f = max(1, math.ceil(max(h, w) / edge))
    if f == 1:
        return np.asarray(img, np.float64)
    oh, ow = math.ceil(h / f), math.ceil(w / f)
    pad = np.zeros((oh * f, ow * f) + img.shape[2:], np.float64)
    count = np.zeros((oh * f, ow * f), np.float64)
    pad[:h, :w] = img
    count[:h, :w] = 1.0
    sums = pad.reshape(oh, f, ow, f, *img.shape[2:]).sum(axis=(1, 3))
    counts = count.reshape(oh, f, ow, f).sum(axis=(1, 3))
    return sums / (counts[..., None] if img.ndim == 3 else counts)


def srgb_encode(lin: np.ndarray) -> np.ndarray:
    """The sRGB curve without quantisation, for values in 0..1 (as bench/local/metrics.py encode_srgb)."""
    lin = np.clip(lin, 0.0, 1.0)
    return np.where(lin <= 0.0031308, lin * 12.92, 1.055 * np.power(lin, 1 / 2.4) - 0.055)


def srgb_decode(enc: np.ndarray) -> np.ndarray:
    return np.where(enc <= 0.04045, enc / 12.92, np.power((enc + 0.055) / 1.055, 2.4))


def clipped_share(rgb: np.ndarray, code: int) -> float:
    """Share of pixels whose largest channel reaches `code` once encoded: encoded value · 255 ≥ code − 0.5."""
    return float(np.mean(srgb_encode(rgb.max(axis=-1)) * 255.0 >= code - 0.5))


def oklab_srgb(lin: np.ndarray) -> np.ndarray:
    from measurements.analysis import oklab
    return oklab(lin)


def to_srgb(rgb: np.ndarray, primaries: str) -> np.ndarray:
    return rgb @ P3_TO_SRGB.T if primaries == "p3" else rgb


# -- Warmth and Tint ---------------------------------------------------------------------------------

def _iq(c: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """I, Q and the weight chroma^0.4 of linear sRGB colours, as warmthTint in exposure.frag sees them."""
    q = np.clip(c @ WB_PRIMARIES.T, 0.0, 1.0)
    yiq = np.sqrt(np.sqrt(q)) @ YIQ.T
    chroma = np.minimum(1.0, 2.0 * np.hypot(yiq[..., 1], yiq[..., 2]))
    return yiq[..., 1:], np.where(chroma > 0, np.power(np.maximum(chroma, 1e-300), 0.4), 0.0)


def warmth_tint(c: np.ndarray, shift: np.ndarray) -> np.ndarray:
    """warmthTint of exposure.frag on linear sRGB colours (n, 3): I and Q of the fourth root move by w · shift."""
    q = c @ WB_PRIMARIES.T
    k = np.clip(q, 0.0, 1.0)
    yiq = np.sqrt(np.sqrt(k)) @ YIQ.T
    chroma = np.minimum(1.0, 2.0 * np.hypot(yiq[:, 1], yiq[:, 2]))
    w = np.where(chroma > 0, np.power(np.maximum(chroma, 1e-300), 0.4), 0.0)
    yiq[:, 1:] += w[:, None] * shift[None, :]
    r = np.maximum(yiq @ np.linalg.inv(YIQ).T, 0.0) ** 4
    return (r + (q - k)) @ np.linalg.inv(WB_PRIMARIES).T


def light(c: np.ndarray, p: float) -> np.ndarray:
    """Shades of grey: the colour of the light as the Minkowski p-mean of every channel."""
    return np.power(np.power(np.maximum(c, 0.0), p).mean(axis=0), 1.0 / p)


def wb_sliders(pixels: np.ndarray, primaries: str, cfg: dict, sliders_cfg: dict | None = None,
               free: tuple[str, ...] = ("warmth", "tint")) -> tuple[float, float, float]:
    """Warmth and Tint that make the light of `pixels` (linear RGB (n, 3) in `primaries`) neutral, times
    wbStrength, and the length of the cast (I, Q of the light before).

    The shift of exposure.frag moves every pixel by its own weight w, so the light of the corrected pixels is
    found by applying warmthTint to them: Newton steps on the shift, from the guess −(I, Q) / mean w, until
    the light has I = Q = 0. The shift is scale · (warmthTemp · warmth/100 · temp + tint/100 · tintDir); that
    2 x 2 system gives Warmth and Tint. When only one of them is `free` (the other is not in W and already in
    the pixels as the person set it), the shift moves along that slider alone and Gauss-Newton steps make the
    cast as small as that slider can."""
    import slidermap
    cs = (sliders_cfg or slidermap.load())["colourShift"]
    a = cfg["a"]
    c = to_srgb(np.asarray(pixels, np.float64), primaries)
    iq0, _ = _iq(light(c, a["wbP"]))
    _, w = _iq(c)
    mean_w = float(w.mean())
    if mean_w <= 0:
        return 0.0, 0.0, float(np.hypot(*iq0))

    def residual(shift: np.ndarray) -> np.ndarray:
        return _iq(light(warmth_tint(c, shift), a["wbP"]))[0]

    basis = cs["scale"] * np.array([[cs["warmthTemp"] * cs["temp"][0] / 100.0, cs["tint"][0] / 100.0],
                                    [cs["warmthTemp"] * cs["temp"][1] / 100.0, cs["tint"][1] / 100.0]])
    s = a["wbStrength"]
    if len(free) == 1:
        col = basis[:, 0 if free[0] == "warmth" else 1]
        t = float(np.dot(-iq0 / mean_w, col) / np.dot(col, col))
        for _ in range(WB_STEPS):
            r = residual(t * col)
            jac = (residual((t + 1e-2) * col) - r) / 1e-2
            if float(np.dot(jac, jac)) < 1e-30:
                break
            t -= float(np.dot(jac, r) / np.dot(jac, jac))
        return (s * t, 0.0, float(np.hypot(*iq0))) if free[0] == "warmth" else (0.0, s * t, float(np.hypot(*iq0)))
    shift = -iq0 / mean_w
    for _ in range(WB_STEPS):
        r = residual(shift)
        if np.hypot(*r) < 1e-7:
            break
        h = 1e-4
        jac = np.column_stack([(residual(shift + d) - r) / h for d in (np.array([h, 0.0]), np.array([0.0, h]))])
        try:
            shift = shift - np.linalg.solve(jac, r)
        except np.linalg.LinAlgError:
            break
    warmth, tint = np.linalg.solve(basis, shift)
    return float(s * warmth), float(s * tint), float(np.hypot(*iq0))


# -- method A -----------------------------------------------------------------------------------------

def _rules_a(m: np.ndarray, current: dict, primaries: str, exposure_bias_ev: float, gain_map: bool,
             cfg: dict) -> dict[str, float]:
    a, protect, w_set = cfg["a"], cfg["protect"], cfg["sliders"]
    rgb = np.asarray(m[..., :3], np.float64)
    y = rgb @ np.array(LUMA[primaries])
    raw: dict[str, float] = {}

    # a. Exposure: the median to a mid grey target, shifted by the photographer's exposure compensation.
    mid = max(percentile(y, 50), 1e-6)
    ev = clamp(math.log2(a["targetMid"] * 2.0 ** (a["biasWeight"] * exposure_bias_ev) / mid), -a["maxEv"], a["maxEv"])
    ev = _protect_exposure(ev, rgb, y, protect)
    raw["exposure"] = 50.0 * ev
    ye = y * 2.0 ** ev

    # b. Black Point: the darkest blackClip share of the pixels to blackTarget.
    low = percentile(ye, 100.0 * a["blackClip"])
    raw["black_point"] = clamp(2000.0 * (low - a["blackTarget"]) / (1.0 - a["blackTarget"]), 0.0, a["maxBlack"]) \
        if low > a["blackTarget"] else 0.0

    # c. Contrast: the spread between the quartiles, in stops, to spreadTarget.
    q1, q3 = max(percentile(ye, 25), 1e-6), max(percentile(ye, 75), 1e-6)
    raw["contrast"] = clamp(a["contrastGain"] * (a["spreadTarget"] - math.log2(q3 / q1)), -a["maxContrast"], a["maxContrast"])

    # d. Highlights: pull the bright end down when it comes close to white (not for a gain map's base image).
    h = percentile(ye, 99)
    raw["highlights"] = clamp(-100.0 * a["hiGain"] * (h - a["hiStart"]) / (1.0 - a["hiStart"]), -a["maxHighlights"], 0.0) \
        if not gain_map and h > a["hiStart"] else 0.0

    # e. Shadows: the gain an exposure fusion of three exposures gives the darkest pixels, through the table.
    table = a.get("shadowsTable") or []
    gains, steps = [t[0] for t in table], [t[1] for t in table]
    raw["shadows"] = clamp(float(np.interp(fusion_gain(y, ev, a), gains, steps)), 0.0, a["maxShadows"]) if table else 0.0

    # f. Vibrance and Saturation: the mean Oklab chroma of the mid tones to chromaTarget.
    lo, hi = percentile(ye, 5), percentile(ye, 95)
    sel = (ye >= lo) & (ye <= hi)
    lab = oklab_srgb(np.clip(to_srgb(rgb[sel] * 2.0 ** ev, primaries), 0.0, 1.0))
    chroma = float(np.hypot(lab[:, 1], lab[:, 2]).mean()) if len(lab) else a["chromaTarget"]
    raw["vibrance"] = clamp(a["vibGain"] * (a["chromaTarget"] - chroma), 0.0, a["maxVibrance"])
    raw["saturation"] = clamp(a["satGain"] * (a["chromaTarget"] - chroma), -30.0, 30.0)

    # g. Brilliance: only for a wide spread between the 5th and 95th percentile. Brightness stays.
    d = math.log2(max(percentile(y, 95), 1e-6) / max(percentile(y, 5), 1e-6))
    raw["brilliance"] = clamp(a["brilGain"] * max(0.0, d - a["brilSpread"]), 0.0, a["maxBrilliance"])
    raw["brightness"] = 0.0

    # h. Warmth and Tint: shades of grey, unless the cast is small or one hue fills the frame.
    raw["warmth"], raw["tint"] = float(current.get("warmth", 0)), float(current.get("tint", 0))
    if "warmth" in w_set or "tint" in w_set:
        small = block_mean(rgb, WB_EDGE)
        ys = small @ np.array(LUMA[primaries])
        sel = (ys > 0.02) & (small.max(axis=-1) < 0.95)
        if sel.any():
            e = light(small[sel], a["wbP"])
            free = tuple(k for k in ("warmth", "tint") if k in w_set)
            warmth, tint, cast = wb_sliders(small[sel], primaries, cfg, free=free)
            lab = oklab_srgb(np.clip(to_srgb(small[sel], primaries), 0.0, None))
            le = oklab_srgb(np.clip(to_srgb(e, primaries), 0.0, None))
            angle = np.degrees(np.arctan2(lab[:, 2], lab[:, 1]))
            cast_angle = math.degrees(math.atan2(le[2], le[1]))
            diff = np.abs((angle - cast_angle + 180.0) % 360.0 - 180.0)
            dominant = float(np.mean((np.hypot(lab[:, 1], lab[:, 2]) > a["domChroma"]) & (diff <= a["domDeg"])))
            if cast >= a["wbMin"] and dominant <= a["domShare"]:
                if "warmth" in w_set:
                    raw["warmth"] = clamp(warmth, -a["maxWb"], a["maxWb"])
                if "tint" in w_set:
                    raw["tint"] = clamp(tint, -a["maxWb"], a["maxWb"])
    return raw


# -- methods C and Rich -------------------------------------------------------------------------------

METHODS = ("a", "c", "rich")

LIGHT_KEYS = ("brilliance", "brightness", "contrast", "highlights", "shadows", "black_point")
COLOUR_KEYS = ("saturation", "vibrance")


def lab_statistics(rgb: np.ndarray, primaries: str) -> dict[str, float]:
    """What the models read from the measure image, by name: L* at the percentiles 25, 50 and 75 (L25, L50, L75),
    the means of a* and b*, and the mean chroma."""
    from auto.colour import lin_to_xyz, xyz_to_lab
    lab = xyz_to_lab(lin_to_xyz(np.maximum(rgb, 0.0), primaries))
    return {**{f"L{q}": percentile(lab[..., 0], q) for q in (25, 50, 75)},
            "a": float(lab[..., 1].mean()), "b": float(lab[..., 2].mean()),
            "chroma": float(np.hypot(lab[..., 1], lab[..., 2]).mean())}


def linear(model: dict, scale: dict, features: list[float]) -> float:
    """The linear model `model` (weights, intercept) on `features`, centred and scaled by mean and std of `scale`."""
    x = model["intercept"]
    for value, mean, std, weight in zip(features, scale["mean"], scale["std"], model["weights"]):
        x += weight * ((value - mean) / std)
    return x


def strength(model: dict, features: list[float], top: float) -> float:
    """The linear model `model` (mean and std of the features, weights, intercept), held to 0..top."""
    return clamp(linear(model, model, features), 0.0, top)


def _rules_c(m: np.ndarray, primaries: str, cfg: dict) -> dict[str, float]:
    """One recipe of slider values, its light and its colour part each scaled by a strength read from the picture."""
    c = cfg["c"]
    s = lab_statistics(np.asarray(m[..., :3], np.float64), primaries)
    light = strength(c["light"], [s["L25"], s["L50"], s["L75"]], c["maxStrength"])
    colour = strength(c["colour"], [s["L50"], s["chroma"]], c["maxStrength"])
    factor = {**dict.fromkeys(LIGHT_KEYS, light), **dict.fromkeys(COLOUR_KEYS, colour)}
    return {k: clamp(v * factor.get(k, 1.0), *RANGES[k]) for k, v in c["recipe"].items()}


QUARTILES = ("L25", "L50", "L75")  # the features of a block "rich" that names none


def _rules_rich(m: np.ndarray, primaries: str, cfg: dict) -> dict[str, float]:
    """A linear model per slider on the features the block names, each held to the range of its fit."""
    c = cfg["rich"]
    s = lab_statistics(np.asarray(m[..., :3], np.float64), primaries)
    features = [s[name] for name in c["features"].get("names", QUARTILES)]
    return {k: clamp(linear(model, c["features"], features), *model["range"]) for k, model in c["models"].items()}


def method_settings(cfg: dict, method: str) -> tuple[list[str], dict]:
    """The sliders a method sets (W) and its highlight limits: its own, or the ones at the top of auto.json."""
    if method not in METHODS:
        raise ValueError(f"unknown method {method!r} in auto.json")
    own = cfg[method]
    return own.get("sliders", cfg["sliders"]), own.get("protect", cfg["protect"])


def fusion_gain(y: np.ndarray, ev: float, a: dict) -> float:
    """Mean gain an exposure fusion (exposures −1, 0, +1 stop around ev; weight a Gauss around 0.5 in the
    encoded value) gives the darkest darkShare of the pixels, on the luminance at SHADOW_EDGE px."""
    small = block_mean(np.asarray(y, np.float64), SHADOW_EDGE)
    base = np.maximum(small * 2.0 ** ev, 1e-6)
    enc = [srgb_encode(np.minimum(1.0, small * 2.0 ** (ev + k))) for k in (-1, 0, 1)]
    weights = [np.exp(-((e - 0.5) ** 2) / (2.0 * a["fusionSigma"] ** 2)) for e in enc]
    fused = sum(w * e for w, e in zip(weights, enc)) / np.maximum(sum(weights), 1e-12)
    gain = srgb_decode(fused) / base
    cut = percentile(base, 100.0 * a["darkShare"])
    return float(gain[base <= cut].mean())


def _protect_exposure(ev: float, rgb: np.ndarray, y: np.ndarray, protect: dict) -> float:
    """Highlight protection of every method: a raise of the exposure stops at p99Limit for the 99th percentile
    of the luminance and is halved until the share of clipped pixels grows by at most maxClipIncrease."""
    if ev <= 0:
        return ev
    p99 = percentile(y, 99)
    ev = min(ev, max(0.0, math.log2(protect["p99Limit"] / p99)) if p99 > 0 else ev)
    base = clipped_share(rgb, protect["clipCode"])
    for _ in range(12):
        if clipped_share(rgb * 2.0 ** ev, protect["clipCode"]) - base <= protect["maxClipIncrease"]:
            break
        ev /= 2.0
    return ev


# Values that only darken the bright end and so never add clipping: the protection leaves them as they are.
DARKENING = {"exposure", "brightness", "highlights"}  # when negative
CLIP_STEPS = 8
CLIP_SHRINK = 0.7
# With lightFirst in `protect`, the values that shrink alone in the first rounds; the colours follow after them.
LIGHT = {"exposure", "highlights", "shadows", "contrast"}


def _cached(measure: Measure) -> Measure:
    """The same measure, made once per set of slider values."""
    memo: dict = {}

    def cached(sliders: dict) -> np.ndarray:
        key = tuple(sorted((k, v) for k, v in sliders.items() if v))
        if key not in memo:
            memo[key] = measure(dict(key))
        return memo[key]
    return cached


def _protect_clipping(measure: Measure, base: dict, raw: dict[str, float], w_set: list[str],
                      protect: dict, primaries: str, against_start: bool = False) -> dict[str, float]:
    """Highlight protection of the whole result: while the values let the share of clipped pixels of the measure
    image grow by more than maxClipIncrease, or a raised exposure ends with the 99th percentile of the luminance
    above p99Limit, every value except a darkening one shrinks by CLIP_SHRINK (brilliance and black point can
    brighten the highlights in either direction); after CLIP_STEPS rounds those values are 0. In the first
    `lightFirst` rounds (0 when the block has none) only the values in LIGHT shrink.

    With `against_start` (methods C and Rich) p99Limit holds whatever the exposure: the result is too bright when its 99th
    percentile lies above the limit and above that of the image without Auto."""
    code, limit = protect["clipCode"], protect["maxClipIncrease"]
    start = np.asarray(measure(base)[..., :3], np.float64)
    before = clipped_share(start, code)
    start_p99 = percentile(start @ np.array(LUMA[primaries]), 99) if against_start else None
    raw = dict(raw)
    for step in range(CLIP_STEPS + 1):
        values = {k: rnd(v) for k, v in raw.items() if k in w_set and rnd(v)}
        rgb = np.asarray(measure({**base, **values})[..., :3], np.float64)
        y = rgb @ np.array(LUMA[primaries])
        if start_p99 is None:
            too_bright = values.get("exposure", 0) > 0 and percentile(y, 99) > protect["p99Limit"]
        else:
            too_bright = percentile(y, 99) > max(protect["p99Limit"], start_p99)
        if clipped_share(rgb, code) - before <= limit and not too_bright:
            break
        for key, v in raw.items():
            if not (key in DARKENING and v < 0) and (key in LIGHT or step >= protect.get("lightFirst", 0)):
                raw[key] = 0.0 if step == CLIP_STEPS - 1 else v * CLIP_SHRINK
    return raw


def compute_raw(measure: Measure, current: dict, primaries: str, exposure_bias_ev: float, gain_map: bool,
                cfg: dict, method: str | None = None) -> tuple[dict[str, int], dict[str, float]]:
    """The values of W (whole numbers in range) and the same values before rounding. `method` overrides
    cfg["method"], for comparing the candidates."""
    method = method or cfg["method"]
    w_set, protect = method_settings(cfg, method)
    measure = _cached(measure)
    zeroed = {k: v for k, v in current.items() if k not in w_set and v}
    if method == "a":
        raw = _rules_a(measure(zeroed), current, primaries, exposure_bias_ev, gain_map, cfg)
    else:
        raw = (_rules_c if method == "c" else _rules_rich)(measure(zeroed), primaries, cfg)
    raw = _protect_clipping(measure, zeroed, raw, w_set, protect, primaries, against_start=method != "a")
    values = {}
    for key in w_set:
        lo, hi = RANGES[key]
        values[key] = int(clamp(rnd(raw.get(key, 0.0)), lo, hi))
    return values, {k: raw.get(k, 0.0) for k in w_set}


def compute(measure: Measure, current: dict, primaries: str, exposure_bias_ev: float, gain_map: bool,
            cfg: dict, method: str | None = None) -> dict[str, int]:
    return compute_raw(measure, current, primaries, exposure_bias_ev, gain_map, cfg, method)[0]


def filter_values(measure: Measure, primaries: str, model: dict) -> tuple[dict[str, int], dict[str, float]]:
    """The slider values a filter computes for a photo, and the same before rounding: the block `model` of its
    file under shader/looks, run on the photo with no edits as the method it names, or "rich"."""
    method = model.get("method", "rich")
    cfg = {method: model, "sliders": model["sliders"], "protect": model["protect"]}
    return compute_raw(measure, {}, primaries, 0.0, False, cfg, method)


# -- calibration of the Shadows table ----------------------------------------------------------------

def calibrate(renderer, cfg: dict | None = None) -> list[list[float]]:
    """Pairs [g, v]: the gain the Shadows slider v gives the darkest pixels of a grey ramp, measured the same
    way as the fusion gain, so the table maps a fusion gain to the slider value that lifts as much."""
    import fructus_render as fr
    a = (cfg or load())["a"]
    y = np.geomspace(0.001, 1.0, 512)
    ramp = np.zeros((64, 512, 4), np.float32)
    ramp[..., :3] = y[None, :, None]
    ramp[..., 3] = 1.0
    base = None
    table = []
    for v in CAL_VALUES:
        m = renderer.measure(ramp, fr.Params(sliders={"shadows": v} if v else {}, transfer=1))
        lum = block_mean(np.asarray(m[..., :3], np.float64) @ np.array(LUMA["srgb"]), SHADOW_EDGE)
        if base is None:
            base = np.maximum(lum, 1e-6)
        cut = percentile(base, 100.0 * a["darkShare"])
        table.append([round(float((lum / base)[base <= cut].mean()), 4), v])
    return table


# -- the check file that binds AutoAdjust.kt to this file --------------------------------------------

CHECK_PATH = HERE / "reference" / "auto-check.json"
CHECK_SIZE = (16, 24)  # height, width of the synthetic sources
HALF_STEP_GAP = 1e-4


def _scene(scale: float = 1.0) -> np.ndarray:
    """The plain scene of the tests (sky ramp, grass, grey card, red and blue patches, a dark band), 240 x 320."""
    h, w = 240, 320
    img = np.zeros((h, w, 3))
    t = np.linspace(0, 1, h // 2)[:, None, None]
    img[:h // 2] = (1 - t) * np.array([0.10, 0.25, 0.70]) + t * np.array([0.55, 0.65, 0.85])
    img[h // 2:] = (0.05, 0.15, 0.03)
    img[150:200, 20:80] = 0.2
    img[150:200, 120:180] = (0.45, 0.03, 0.03)
    img[150:200, 220:280] = (0.03, 0.05, 0.40)
    img[130:140] = 0.004
    return img * scale


def check_scenes() -> list[dict]:
    """The eight cases of the check file: the pitfalls of the tests on small sources."""
    y = np.linspace(0, 1, 240)[:, None, None]
    sunset = np.broadcast_to((1 - y) * np.array([0.90, 0.35, 0.05]) + y * np.array([0.30, 0.08, 0.02]), (240, 320, 3))
    low_key = np.full((240, 320, 3), 0.01)
    low_key[:24] = 0.8
    green = np.clip(np.array([0.05, 0.40, 0.04]) * np.random.default_rng(3).uniform(0.5, 1.5, (240, 320, 1)), 0, 1)
    skin = _scene()
    skin[40:220, 60:260] = (0.55, 0.32, 0.22)
    gain = _scene(0.6)
    gain[:24] = 0.97
    return [
        {"name": "sunset", "image": sunset, "current": {"warmth": 12, "tint": -3}},
        {"name": "low key", "image": low_key, "current": {}},
        {"name": "dominant hue", "image": green, "current": {"warmth": -8, "tint": 5}},
        {"name": "skin", "image": skin, "current": {"vignette": 20}},
        {"name": "underexposed", "image": _scene(0.25), "current": {"exposure": -50}},
        {"name": "exif -1 EV", "image": _scene(1.4), "current": {}, "exposureBiasEv": -1.0},
        {"name": "gain map", "image": gain, "current": {}, "gainMap": True},
        {"name": "display p3", "image": _scene(), "current": {"saturation": 10}, "primaries": "p3"},
    ]


def _small(img: np.ndarray) -> np.ndarray:
    h, w = CHECK_SIZE
    rows = np.arange(h) * img.shape[0] // h
    cols = np.arange(w) * img.shape[1] // w
    return np.asarray(img[rows][:, cols], np.float64)


def _seven(a: np.ndarray) -> np.ndarray:
    """Float32 values as the check file holds them: 7 significant digits, read back as float32 (as Kotlin does)."""
    return np.array([float(f"{x:.7g}") for x in np.asarray(a, np.float32).ravel()], np.float64).astype(np.float32).reshape(a.shape)


def check_file(renderer, cfg: dict | None = None) -> dict:
    """The content of bench/reference/auto-check.json: every scene with every method, and per case every call
    of `measure` (the requested slider values and the image it gave), the values before rounding and the result."""
    import fructus_render as fr
    cfg = cfg or load()
    cases = []
    for method, scene in ((m, s) for m in METHODS for s in check_scenes()):
        src = _small(scene["image"])
        h, w = src.shape[:2]
        rgba = np.dstack([src, np.ones((h, w))]).astype(np.float32)
        primaries = scene.get("primaries", "srgb")
        calls = []

        def measure(sliders, rgba=rgba, primaries=primaries, calls=calls):
            m = _seven(renderer.measure(rgba, fr.Params(sliders=sliders, primaries=primaries, transfer=1)))
            calls.append({"sliders": dict(sliders), "width": int(m.shape[1]), "height": int(m.shape[0]),
                          "rgba": [float(f"{x:.7g}") for x in m.ravel()]})
            return m

        bias, gain_map = scene.get("exposureBiasEv", 0.0), scene.get("gainMap", False)
        values, raw = compute_raw(measure, scene["current"], primaries, bias, gain_map, cfg, method)
        for key, v in raw.items():
            if abs((v - math.floor(v)) - 0.5) < HALF_STEP_GAP:
                raise ValueError(f"case {scene['name']}, method {method}: {key} = {v} lies on a half step; change the scene")
        cases.append({"method": method, "name": scene["name"], "current": scene["current"], "primaries": primaries,
                      "exposureBiasEv": bias, "gainMap": gain_map, "calls": calls,
                      "raw": {k: float(v) for k, v in raw.items()}, "values": values})
    return {"comment": "Auto on small synthetic sources, written by `automap.py check-file --write`; AutoAdjustTest.kt "
                       "and bench/tests/test_automap.py replay the recorded measure images and compare their values.",
            "method": cfg["method"], "cases": cases}


def filter_check_path(key: str) -> Path:
    return HERE / "reference" / f"{key}-check.json"


# Slider values a person may have set, the strength, and those Auto set, for the sum with the values of a filter.
EFFECTIVE_CASES = (({}, 100, {}), ({}, 0, {}), ({"exposure": 10, "warmth": -5}, 100, {}),
                   ({"shadows": -20, "sharpness": 30}, 50, {}), ({"exposure": 100, "black_point": -100}, 70, {}),
                   ({"highlights": 12}, 37, {}), ({}, 100, {"exposure": 18, "highlights": -30, "warmth": 9}),
                   ({"exposure": 7, "tint": -4}, 40, {"exposure": 18, "highlights": -31, "warmth": 9}),
                   ({"contrast": 95}, 0, {"contrast": 20}))


def filter_check_file(renderer, key: str) -> dict:
    """The content of bench/reference/KEY-check.json: per scene every call of `measure` and the values the filter
    computes, then sums of a person's sliders with the values of the first scene at a strength."""
    import filtermap
    import fructus_render as fr
    model = filtermap.model(key)
    if model is None:
        raise ValueError(f"filter {key} has no block \"model\"")
    cases = []
    for scene in check_scenes():
        src = _small(scene["image"])
        h, w = src.shape[:2]
        rgba = np.dstack([src, np.ones((h, w))]).astype(np.float32)
        primaries = scene.get("primaries", "srgb")
        calls = []

        def measure(sliders, rgba=rgba, primaries=primaries, calls=calls):
            m = _seven(renderer.measure(rgba, fr.Params(sliders=sliders, primaries=primaries, transfer=1)))
            calls.append({"sliders": dict(sliders), "width": int(m.shape[1]), "height": int(m.shape[0]),
                          "rgba": [float(f"{x:.7g}") for x in m.ravel()]})
            return m

        values, raw = filter_values(measure, primaries, model)
        for name, v in raw.items():
            if abs((v - math.floor(v)) - 0.5) < HALF_STEP_GAP:
                raise ValueError(f"case {scene['name']}: {name} = {v} lies on a half step; change the scene")
        cases.append({"name": scene["name"], "primaries": primaries, "calls": calls,
                      "raw": {k: float(v) for k, v in raw.items()}, "values": values})
    values = cases[0]["values"]
    effective = [{"current": current, "strength": strength, "auto": auto,
                  "sliders": filtermap.effective(current, values, strength, auto)}
                 for current, strength, auto in EFFECTIVE_CASES]
    return {"comment": f"The sliders the filter {key} computes, on small synthetic sources, written by `automap.py "
                       f"check-file --filter {key} --write`; FilterModelTest.kt and bench/tests/test_automap.py replay "
                       "the recorded measure images and compare their values.",
            "filter": key, "cases": cases, "effective": effective}


# -- the command line ----------------------------------------------------------------------------------

EPILOG = f"""examples:
  Auto values for one photo:
    python3 bench/{PROG} run --image ~/Bilder/fructus-auto-1/images/train01_sunset_golden-hour-on-uz-campus.jpg
  The same after a manual edit outside W:
    python3 bench/{PROG} run --image PHOTO.jpg --current '{{"vignette": 20}}'
  Write the check file that AutoAdjustTest.kt reads:
    python3 bench/{PROG} check-file --write
  Write the check file of the sliders a filter computes, which FilterModelTest.kt reads:
    python3 bench/{PROG} check-file --filter athletic --write
  Measure the Shadows table and write it to auto.json:
    python3 bench/{PROG} calibrate --write

exit status: 0 done, 1 file missing or unreadable, 2 wrong call"""


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog=PROG, description="Auto slider values from the measure image (method of auto.json).",
                                epilog=EPILOG, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="command", required=True, metavar="COMMAND")
    r = sub.add_parser("run", help="print the Auto values of one photo as JSON")
    r.add_argument("--image", type=Path, required=True, help="a JPEG or PNG")
    r.add_argument("--current", default="{}", help="slider values already set, as JSON")
    r.add_argument("--bias", type=float, default=None, help="exposure compensation in EV (default: from EXIF)")
    r.add_argument("--gain-map", action="store_true", help="the photo carries an Ultra HDR gain map")
    r.add_argument("--method", choices=METHODS, help="method to use (default: that of auto.json)")
    k = sub.add_parser("check-file", help="record Auto on small synthetic sources for AutoAdjustTest.kt")
    k.add_argument("--write", action="store_true", help="write the check file instead of printing a summary")
    k.add_argument("--filter", metavar="KEY", help="record the sliders the filter KEY computes (KEY-check.json)")
    c = sub.add_parser("calibrate", help="measure the Shadows table")
    c.add_argument("--write", action="store_true", help="write the table to auto.json instead of printing it")
    return p


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    try:
        import fructus_render as fr
        cfg = load()
        if args.command == "check-file":
            path = filter_check_path(args.filter) if args.filter else CHECK_PATH
            data = filter_check_file(fr.Renderer(), args.filter) if args.filter else check_file(fr.Renderer(), cfg)
            if args.write:
                path.write_text(json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8")
                print(f"wrote {len(data['cases'])} cases to {path}")
            else:
                for case in data["cases"]:
                    method = case.get("method", args.filter)
                    print(f"{method}  {case['name']:<14} {len(case['calls'])} measures  {json.dumps(case['values'])}")
            return 0
        if args.command == "calibrate":
            table = calibrate(fr.Renderer(), cfg)
            if args.write:
                text = AUTO_PATH.read_text(encoding="utf-8")
                data = json.loads(text)
                data["a"]["shadowsTable"] = table
                AUTO_PATH.write_text(dump(data), encoding="utf-8")
                print(f"wrote {len(table)} pairs to {AUTO_PATH}")
            else:
                print(json.dumps(table))
            return 0
        try:
            current = json.loads(args.current)
        except json.JSONDecodeError as error:
            print(f"{PROG}: error: --current is no JSON object ({error})", file=sys.stderr)
            return 2
        from PIL import Image
        from auto import data
        rgba, primaries = data.load_rgba(args.image)
        with Image.open(args.image) as im:
            bias = data.exposure_bias(im) if args.bias is None else args.bias
        renderer = fr.Renderer()
        prim = primaries or "srgb"
        values, raw = compute_raw(lambda s: renderer.measure(rgba, fr.Params(sliders=s, primaries=prim)), current, prim,
                                  bias, args.gain_map, cfg, args.method)
        print(json.dumps({"values": values, "raw": {k: round(v, 3) for k, v in raw.items()}}))
        return 0
    except (OSError, ValueError, KeyError) as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1


def dump(data: dict) -> str:
    """auto.json as written by hand: one line per top-level entry and per constant of a method."""
    lines = []
    for key, value in data.items():
        if isinstance(value, dict) and key != "protect":
            inner = ",\n".join(f"    {json.dumps(k)}: {json.dumps(v)}" for k, v in value.items())
            lines.append(f"  {json.dumps(key)}: {{\n{inner}\n  }}")
        else:
            lines.append(f"  {json.dumps(key)}: {json.dumps(value, ensure_ascii=False)}")
    return "{\n" + ",\n".join(lines) + "\n}\n"


if __name__ == "__main__":
    sys.exit(main())
