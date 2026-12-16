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
                      protect: dict, primaries: str) -> dict[str, float]:
    """Highlight protection of the whole result: while the values let the share of clipped pixels of the measure
    image grow by more than maxClipIncrease, or a raised exposure ends with the 99th percentile of the luminance
    above p99Limit, every value except a darkening one shrinks by CLIP_SHRINK (brilliance and black point can
    brighten the highlights in either direction); after CLIP_STEPS rounds those values are 0."""
    code, limit = protect["clipCode"], protect["maxClipIncrease"]
    before = clipped_share(np.asarray(measure(base)[..., :3], np.float64), code)
    raw = dict(raw)
    for step in range(CLIP_STEPS + 1):
        values = {k: rnd(v) for k, v in raw.items() if k in w_set and rnd(v)}
        rgb = np.asarray(measure({**base, **values})[..., :3], np.float64)
        y = rgb @ np.array(LUMA[primaries])
        too_bright = values.get("exposure", 0) > 0 and percentile(y, 99) > protect["p99Limit"]
        if clipped_share(rgb, code) - before <= limit and not too_bright:
            break
        for key, v in raw.items():
            if not (key in DARKENING and v < 0):
                raw[key] = 0.0 if step == CLIP_STEPS - 1 else v * CLIP_SHRINK
    return raw


def compute_raw(measure: Measure, current: dict, primaries: str, exposure_bias_ev: float, gain_map: bool,
                cfg: dict, method: str | None = None) -> tuple[dict[str, int], dict[str, float]]:
    """The values of W (whole numbers in range) and the same values before rounding. `method` overrides
    cfg["method"], for comparing the candidates."""
    w_set = cfg["sliders"]
    method = method or cfg["method"]
    measure = _cached(measure)
    zeroed = {k: v for k, v in current.items() if k not in w_set and v}
    if method == "a":
        raw = _rules_a(measure(zeroed), current, primaries, exposure_bias_ev, gain_map, cfg)
    elif method == "b":
        raw = _chain_b(measure, current, primaries, exposure_bias_ev, gain_map, cfg)
    else:
        raise ValueError(f"unknown method {method!r} in auto.json")
    raw = _protect_clipping(measure, zeroed, raw, w_set, cfg["protect"], primaries)
    values = {}
    for key in w_set:
        lo, hi = RANGES[key]
        values[key] = int(clamp(rnd(raw.get(key, 0.0)), lo, hi))
    return values, {k: raw.get(k, 0.0) for k in w_set}


def compute(measure: Measure, current: dict, primaries: str, exposure_bias_ev: float, gain_map: bool,
            cfg: dict, method: str | None = None) -> dict[str, int]:
    return compute_raw(measure, current, primaries, exposure_bias_ev, gain_map, cfg, method)[0]


# -- method B: a chain of stages, each measuring the image after the stages before ---------------------

STAGES = (("exposure",), ("warmth", "tint"), ("vibrance", "saturation"),
          ("contrast", "brightness", "black_point", "highlights", "brilliance"), ("shadows",))
FEATURE_PERCENTILES = (0.1, 1, 5, 10, 25, 50, 75, 90, 95, 99, 99.9)
FEATURES = (tuple(f"log2 P{q}" for q in FEATURE_PERCENTILES)
            + ("clipped", "chroma", "skin", "cast I", "cast Q", "structure P10", "structure P25", "structure P50",
               "exif bias", "gain map"))
LAMBDAS = (0.1, 1.0, 10.0, 100.0)


def skin_mask(rgb: np.ndarray, primaries: str) -> np.ndarray:
    """Skin by colour: Cb 77..127 and Cr 133..173 of the 8-bit codes (sRGB curve), luminance above 0.05."""
    codes = srgb_encode(to_srgb(rgb, primaries)) * 255.0
    r, g, b = codes[..., 0], codes[..., 1], codes[..., 2]
    cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b
    cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b
    y = rgb @ np.array(LUMA[primaries])
    return (cb >= 77) & (cb <= 127) & (cr >= 133) & (cr <= 173) & (y > 0.05)


def chroma_without_skin(rgb: np.ndarray, primaries: str, skin: np.ndarray) -> float:
    rest = rgb[~skin]
    if len(rest) == 0:
        return 0.0
    lab = oklab_srgb(np.clip(to_srgb(rest, primaries), 0.0, 1.0))
    return float(np.hypot(lab[:, 1], lab[:, 2]).mean())


def features(img: np.ndarray, primaries: str, exposure_bias_ev: float = 0.0, gain_map: bool = False,
             protect: dict | None = None) -> np.ndarray:
    """The features of method B for one measure image, in the order of FEATURES."""
    protect = protect or {"clipCode": 250}
    rgb = np.asarray(img[..., :3], np.float64)
    y = rgb @ np.array(LUMA[primaries])
    logs = [math.log2(max(percentile(y, q), 1e-5)) for q in FEATURE_PERCENTILES]
    skin = skin_mask(rgb, primaries)
    small = block_mean(rgb, WB_EDGE).reshape(-1, 3)
    iq, _ = _iq(light(to_srgb(small, primaries), 6.0))
    ly = np.log2(np.maximum(y, 1e-5))
    gx = np.zeros_like(ly)
    gy = np.zeros_like(ly)
    if min(ly.shape) >= 3:  # Sobel on the log luminance
        p = np.pad(ly, 1, mode="edge")
        gx = (p[:-2, 2:] + 2 * p[1:-1, 2:] + p[2:, 2:]) - (p[:-2, :-2] + 2 * p[1:-1, :-2] + p[2:, :-2])
        gy = (p[2:, :-2] + 2 * p[2:, 1:-1] + p[2:, 2:]) - (p[:-2, :-2] + 2 * p[:-2, 1:-1] + p[:-2, 2:])
    weight = np.hypot(gx, gy).ravel()
    order = np.argsort(y.ravel())
    cum = np.cumsum(weight[order])
    structure = []
    for q in (10, 25, 50):
        if cum[-1] <= 0:
            structure.append(logs[FEATURE_PERCENTILES.index(q)])
        else:
            structure.append(math.log2(max(float(y.ravel()[order][np.searchsorted(cum, q / 100.0 * cum[-1])]), 1e-5)))
    return np.array(logs + [clipped_share(rgb, protect["clipCode"]), chroma_without_skin(rgb, primaries, skin),
                            float(skin.mean()), float(iq[0]), float(iq[1])] + structure
                    + [float(exposure_bias_ev), 1.0 if gain_map else 0.0], np.float64)


def predict(b: dict, key: str, f: np.ndarray) -> float:
    """Ridge prediction of one slider from standardised features."""
    z = (f - np.array(b["mean"][key])) / np.array(b["std"][key])
    w = np.array(b["ridge"][key])
    return float(w[0] + z @ w[1:])


def _chain_b(measure: Measure, current: dict, primaries: str, exposure_bias_ev: float, gain_map: bool,
             cfg: dict) -> dict[str, float]:
    w_set, b, protect = cfg["sliders"], cfg["b"], cfg["protect"]
    base = {k: v for k, v in current.items() if k not in w_set and v}
    raw: dict[str, float] = {}
    for stage in STAGES:
        keys = [k for k in stage if k in w_set]
        if not keys:
            continue
        img = measure({**base, **{k: rnd(v) for k, v in raw.items() if rnd(v)}})
        f = features(img, primaries, exposure_bias_ev, gain_map, protect)
        for key in keys:
            limit = b["max"].get(key, 60)
            raw[key] = clamp(predict(b, key, f), -limit, limit)
        if "exposure" in keys:
            rgb = np.asarray(img[..., :3], np.float64)
            raw["exposure"] = 50.0 * _protect_exposure(raw["exposure"] / 50.0, rgb, rgb @ np.array(LUMA[primaries]), protect)
        for key in ("warmth", "tint"):
            if key in keys:
                raw[key] *= 1.0 - 0.5 * f[FEATURES.index("skin")]
    return raw


def fit_ridge(x: np.ndarray, y: np.ndarray, lambdas=LAMBDAS) -> dict:
    """Ridge regression with the lambda of the smallest leave-one-out error; features standardised first, the
    intercept not penalised. Returns mean, std, coefficients [intercept, weights...], lambda and that error."""
    x, y = np.asarray(x, np.float64), np.asarray(y, np.float64)
    mean, std = x.mean(axis=0), x.std(axis=0)
    std = np.where(std > 1e-12, std, 1.0)
    z = (x - mean) / std
    ym = y.mean()
    best = None
    for lam in lambdas:
        a = z.T @ z + lam * np.eye(z.shape[1])
        hat = z @ np.linalg.solve(a, z.T) + 1.0 / len(y)  # the intercept adds 1/n to every diagonal entry
        w = np.linalg.solve(a, z.T @ (y - ym))
        resid = y - (ym + z @ w)
        loo = float(np.sqrt(np.mean((resid / np.maximum(1.0 - np.diag(hat), 1e-9)) ** 2)))
        if best is None or loo < best["loo"]:
            best = {"mean": mean.tolist(), "std": std.tolist(), "ridge": [float(ym)] + w.tolist(), "lambda": lam, "loo": loo}
    return best


def train_b(samples: dict[str, list[tuple[np.ndarray, float]]], max_value: int = 60) -> dict:
    """Section "b" of auto.json from samples per slider: (features of its stage image, target value)."""
    b = {"lambda": {}, "loo": {}, "max": {}, "mean": {}, "std": {}, "ridge": {}}
    for key, rows in samples.items():
        fit = fit_ridge(np.array([r[0] for r in rows]), np.array([r[1] for r in rows]))
        for part in ("lambda", "mean", "std", "ridge"):
            b[part][key] = fit[part]
        b["loo"][key] = round(fit["loo"], 3)
        b["max"][key] = max_value
    return b


def training_samples(pairs, fits: dict, renderer, w_set: list[str], protect: dict) -> dict[str, list]:
    """Teacher forcing: for every training pair and stage, the features of the measure image with the fitted
    values of the stages before, and the fitted value of each slider of the stage as target."""
    import fructus_render as fr
    from auto import data
    from auto_fit import hand_start
    samples: dict[str, list] = {k: [] for k in w_set}
    for pair in pairs:
        if pair.split != "train" or pair.id not in fits:
            continue
        rgba, _ = data.load_rgba(pair.original)
        fitted = fits[pair.id]["sliders"]
        base = {k: v for k, v in hand_start(pair.hand_edit).items() if k not in w_set}
        done: dict[str, int] = {}
        for stage in STAGES:
            keys = [k for k in stage if k in w_set]
            if not keys:
                continue
            sliders = {**base, **{k: v for k, v in done.items() if v}}
            img = renderer.measure(rgba, fr.Params(sliders=sliders, primaries=pair.primaries))
            f = features(img, pair.primaries, pair.exposure_bias_ev, pair.gain_map, protect)
            for key in keys:
                samples[key].append((f, float(fitted.get(key, 0))))
                done[key] = int(fitted.get(key, 0))
    return samples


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


# -- the command line ----------------------------------------------------------------------------------

EPILOG = f"""examples:
  Auto values for one photo:
    python3 bench/{PROG} run --image ~/Bilder/fructus-auto-1/images/train01_sunset_golden-hour-on-uz-campus.jpg
  The same after a manual edit outside W:
    python3 bench/{PROG} run --image PHOTO.jpg --current '{{"vignette": 20}}'
  Train method B on the iPhone pairs and write it to auto.json:
    python3 bench/{PROG} train-b --data ~/Bilder/fructus-auto-1 --fit ~/Bilder/fructus-auto-1/analysis/fit --write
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
    r.add_argument("--method", choices=("a", "b"), help="method to use (default: that of auto.json)")
    t = sub.add_parser("train-b", help="train the regressions of method B on the training pairs")
    t.add_argument("--data", type=Path, required=True, help="folder of the measurement series")
    t.add_argument("--fit", type=Path, required=True, help="folder holding fit.json of auto_fit.py")
    t.add_argument("--write", action="store_true", help="write section b to auto.json")
    c = sub.add_parser("calibrate", help="measure the Shadows table")
    c.add_argument("--write", action="store_true", help="write the table to auto.json instead of printing it")
    return p


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    try:
        import fructus_render as fr
        cfg = load()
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
        if args.command == "train-b":
            return cmd_train_b(args, fr, cfg)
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


def cmd_train_b(args, fr, cfg: dict) -> int:
    from auto import data
    fit_path = args.fit / "fit.json"
    if not fit_path.is_file():
        print(f"{PROG}: error: {fit_path} is missing; run `auto_fit.py fit` first", file=sys.stderr)
        return 1
    fits = json.loads(fit_path.read_text(encoding="utf-8"))["pairs"]
    pairs = data.load_pairs(args.data)
    train = [p for p in pairs if p.split == "train" and p.id in fits]
    if len(train) < 30:
        print(f"{PROG}: error: only {len(train)} training pairs in fit.json; method B needs at least 30", file=sys.stderr)
        return 1
    samples = training_samples(train, fits, fr.Renderer(), cfg["sliders"], cfg["protect"])
    b = {"comment": "Ridge regressions of method B, trained by `automap.py train-b` on the training pairs.",
         "features": list(FEATURES), **train_b(samples)}
    print(f"{len(train)} training pairs; leave-one-out error in slider steps:")
    for key in cfg["sliders"]:
        print(f"  {key:<12} {b['loo'][key]:6.2f}   lambda {b['lambda'][key]:g}")
    if args.write:
        d = load()
        d["b"] = b
        AUTO_PATH.write_text(dump(d), encoding="utf-8")
        print(f"wrote section b to {AUTO_PATH}")
    return 0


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
