# SPDX-License-Identifier: GPL-3.0-or-later
"""Slider values to shader uniforms; the Python twin of SliderMapping.kt in core/render.

Both read core/render/src/main/assets/shader/sliders.json. `bench/tests/test_slidermap.py` and
SliderMappingTest.kt check them against the same values in bench/referenz/mapping-check.json.
Slider keys are those of the app (`Adjustment.key`): exposure, black_point, brightness, contrast,
highlights, shadows, saturation, vibrance, warmth, tint; values are whole numbers, -100 to 100.
The spatial sliders sharpness (0 to 100) and vignette (-100 to 100) are mapped by `spatial()`; they
need the size of the output as well. The local sliders (Shadows above 0, brilliance -100 to 100,
definition and noise 0 to 100) are mapped by `local()`; they need the size of the source.
"""

from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np

SLIDERS_PATH = Path(__file__).resolve().parent.parent / "core" / "render" / "src" / "main" / "assets" / "shader" / "sliders.json"
KEYS = ("exposure", "black_point", "brightness", "contrast", "highlights", "shadows",
        "saturation", "vibrance", "warmth", "tint")
SPATIAL_KEYS = ("sharpness", "vignette")  # steps 13 and 14
LOCAL_STAGES = ("noise", "local", "definition")  # the stages `local()` switches on
LOCAL_KEYS = ("brilliance", "definition", "noise")  # steps 6, 11 and 2; Shadows above 0 is step 6 as well
PRIMARIES = ("srgb", "p3")  # primaries of the working space; sRGB sources clip in the P3 container


def load(path: Path = SLIDERS_PATH) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def _blend(v: float, values: list[int], rows: list[np.ndarray], neutral: np.ndarray) -> np.ndarray:
    """Linear blend of measured rows at their slider values, with the neutral row at 0."""
    pairs = sorted([(float(x), r) for x, r in zip(values, rows)] + [(0.0, neutral)], key=lambda p: p[0])
    xs = [p[0] for p in pairs]
    if v <= xs[0]:
        return pairs[0][1]
    if v >= xs[-1]:
        return pairs[-1][1]
    i = max(k for k in range(len(xs)) if xs[k] <= v)
    if xs[i] == v:
        return pairs[i][1]
    w = (v - xs[i]) / (xs[i + 1] - xs[i])
    return pairs[i][1] * (1.0 - w) + pairs[i + 1][1] * w


def _table(cfg: dict, name: str, v: float, key: str, neutral: np.ndarray, scale: float) -> np.ndarray:
    t = cfg["tables"][name]
    return _blend(v, t["values"], [np.array(r, np.float64) / scale for r in t[key]], neutral)


def uniforms(sliders: dict[str, int], primaries: str = "srgb", cfg: dict | None = None) -> dict:
    """The numbers the exposure and tone passes take, as numpy arrays and Python numbers.

    Missing sliders count as 0. Shadows above 0 is local and sets nothing here; the spatial sliders
    are mapped by `spatial()`, the local ones by `local()`.
    """
    cfg = cfg or load()
    unknown = set(sliders) - set(KEYS) - set(SPATIAL_KEYS) - set(LOCAL_KEYS)
    if unknown:
        raise KeyError(f"unknown sliders: {sorted(unknown)}")
    v = {k: float(sliders.get(k, 0)) for k in KEYS}
    bits = cfg["stages"]
    curve_knots, chroma_knots = cfg["knots"]["curve"], cfg["knots"]["chroma"]
    ident_curve = np.arange(curve_knots) / (curve_knots - 1)
    curve = np.zeros((curve_knots, 4))
    chroma = np.ones((chroma_knots, 4))
    curve[:, 0] = curve[:, 1] = curve[:, 2] = ident_curve
    stages = 0

    if v["highlights"] != 0:
        stages |= bits["highlights"]
        curve[:, 0] = _table(cfg, "highlights", v["highlights"], "curve", ident_curve, 255.0)
        chroma[:, 0] = _table(cfg, "highlights", v["highlights"], "chroma", np.ones(chroma_knots), 1.0)
    if v["shadows"] < 0:
        stages |= bits["shadows"]
        curve[:, 1] = _table(cfg, "shadows", v["shadows"], "curve", ident_curve, 255.0)
        chroma[:, 1] = _table(cfg, "shadows", v["shadows"], "chroma", np.ones(chroma_knots), 1.0)
    brightness = 0.0
    if v["brightness"] > 0:
        stages |= bits["brightnessUp"]
        b = cfg["brightnessUp"]
        brightness = float(np.interp(v["brightness"], [0.0] + b["values"], [0.0] + b["s"]))
    elif v["brightness"] < 0:
        stages |= bits["brightnessDown"]
        curve[:, 2] = _table(cfg, "brightnessDown", v["brightness"], "curve", ident_curve, 255.0)
    contrast = 0.0
    if v["contrast"] != 0:
        stages |= bits["contrast"]
        contrast = cfg["contrastAmplitude"] * v["contrast"] / 100.0
    wb = np.ones(3)
    for key in ("warmth", "tint"):
        if v[key] != 0:
            stages |= bits["warmthTint"]
            g = cfg[key]
            wb = wb * _blend(v[key], g["values"], [np.array(r) for r in g["gains"]], np.ones(3))
    saturation = 1.0
    if v["saturation"] != 0:
        stages |= bits["saturation"]
        saturation = 1.0 + (v["saturation"] if v["saturation"] < 0 else cfg["saturationGainUp"] * v["saturation"]) / 100.0
    vibrance = np.zeros(3)
    if v["vibrance"] < 0:
        stages |= bits["vibrance"]
        vibrance = np.array([v["vibrance"] / 100.0, 0.0, 1.0])
    elif v["vibrance"] > 0:
        stages |= bits["vibrance"]
        vb = cfg["vibrance"]
        vibrance = np.array([0.0, float(np.interp(v["vibrance"], [0.0] + vb["values"], [0.0] + vb["a"])),
                             float(np.interp(v["vibrance"], [0.0] + vb["values"], [1.0] + vb["p"]))])
    if primaries not in PRIMARIES:
        raise ValueError(f"primaries must be one of {PRIMARIES}")
    eye = np.eye(3)
    clip = cfg["clip"]
    return {
        "u_blackPoint": cfg["blackPointPerUnit"] * v["black_point"],
        "u_ev": cfg["exposureEvPerUnit"] * v["exposure"],
        "u_stages": stages,
        "u_curve": curve, "u_chroma": chroma,
        "u_brightness": brightness, "u_contrast": contrast,
        "u_wbGain": wb, "u_saturation": saturation, "u_vibrance": vibrance,
        "u_clipTo": np.array(clip["srgbToP3"]) if primaries == "srgb" else eye,
        "u_clipFrom": np.array(clip["p3ToSrgb"]) if primaries == "srgb" else eye,
    }


def spatial(sliders: dict[str, int], output_size: tuple[int, int], cfg: dict | None = None) -> dict:
    """Steps 13 and 14: the numbers of the sharpness and vignette passes for an output of the given size.

    `sharpness` and `vignette` say whether the passes run at all (a slider at 0 costs nothing and leaves
    the image exact). `margin` is how many texels around a tile the sharpness passes need (3 sigma, rounded
    up, plus one). The sigma scales with the long edge of the output, so the preview at 2048 px and the
    export look alike.
    """
    cfg = cfg or load()
    width, height = output_size
    sharp, vig = cfg["sharpness"], cfg["vignette"]
    s = float(sliders.get("sharpness", 0))
    v = float(sliders.get("vignette", 0))
    amount = float(np.interp(s, [0.0] + sharp["values"], [0.0] + sharp["amount"]))
    sigma = sharp["sigma"] * max(width, height) / sharp["refEdge"]
    side = vig["dark"] if v > 0 else vig["bright"]
    a = abs(v)
    xs = [0.0] + side["values"]
    strength = float(np.interp(a, xs, [0.0] + side["strength"]))
    r0 = float(np.interp(a, xs, [side["r0"][0]] + side["r0"]))
    r1 = float(np.interp(a, xs, [side["r1"][0]] + side["r1"]))
    return {
        "sharpness": amount > 0.0, "vignette": strength != 0.0,
        "margin": int(math.ceil(3.0 * sigma)) + 1 if amount > 0.0 else 0,
        "u_amount": amount, "u_limit": float(sharp["limit"]) / 255.0, "u_sigma": float(sigma),
        "u_mode": 0 if v >= 0 else 1, "u_strength": strength, "u_r0": r0, "u_r1": r1,
        "u_full": (int(width), int(height)),
    }


def local(sliders: dict[str, int], source_size: tuple[int, int], cfg: dict | None = None) -> dict:
    """Steps 2, 6 and 11: Noise Reduction, Shadows above 0 with Brilliance, and Definition.

    `noise`, `local` and `definition` say whether the passes run at all (a slider at 0 costs nothing and
    leaves the image exact). `preMargin` is how many texels around a tile the noise passes need. `groups`
    holds the uniforms of the passes that name a group in chain.json; `u_k` is the threshold of the noise
    passes per channel; `analysis` is the size of the analysis image the guides are computed from.
    Shadows and Brilliance share step 6: their offsets add up and their gains deviate from 1 by the sum
    of the two deviations.
    """
    cfg = cfg or load()
    c = cfg["local"]
    width, height = source_size
    nodes = 8

    def strength(key: str, value: float) -> float:
        t = c[key]
        return float(np.interp(value, [0.0] + t["values"], [0.0] + t["strength"]))

    def model(key: str, value: float) -> tuple[np.ndarray, np.ndarray]:
        t, s = c[key], strength(key, value)
        return s * np.array(t["a"]) / 255.0, s * (np.array(t["k"]) - 1.0)

    shadows = float(sliders.get("shadows", 0))
    brilliance = float(sliders.get("brilliance", 0))
    a, dk = np.zeros(nodes), np.zeros(nodes)
    if shadows > 0:
        da, ddk = model("shadowsUp", shadows)
        a, dk = a + da, dk + ddk
    if brilliance != 0:
        da, ddk = model("brillianceUp" if brilliance > 0 else "brillianceDown", abs(brilliance))
        a, dk = a + da, dk + ddk
    definition = strength("definition", float(sliders.get("definition", 0)))
    noise = strength("noise", float(sliders.get("noise", 0)))
    edge = cfg_chain_analysis_edge()
    scale = min(1.0, edge / max(width, height))
    aw, ah = max(1, round(width * scale)), max(1, round(height * scale))

    def guide(sigma_frac: float, eps_edge: float) -> dict:
        sigma = sigma_frac * max(aw, ah) / math.sqrt(2.0)
        return {"u_radius": max(1, math.ceil(3.0 * sigma)), "u_sigma": float(sigma), "u_eps": float(eps_edge * eps_edge)}

    g = c["guide"]
    return {
        "noise": noise > 0.0, "local": shadows > 0 or brilliance != 0, "definition": definition > 0.0,
        "preMargin": int(c["noise"]["margin"]) if noise > 0.0 else 0,
        "u_k": (float(noise), float(noise * c["noise"]["chroma"]), float(noise * c["noise"]["chroma"])),
        "analysis": (aw, ah), "u_srcSize": (int(width), int(height)),
        "groups": {
            "local": {"u_A": a, "u_K": 1.0 + dk, "u_detailCap": 0.0},
            "definition": {"u_A": np.zeros(nodes), "u_K": np.full(nodes, 1.0 + definition),
                           "u_detailCap": float(c["definition"]["cap"]) if definition > 0.0 else 0.0},
            "guide_local": guide(g["sigma"], g["edge"]),
            "guide_definition": guide(g["definitionSigma"], g["definitionEdge"]),
        },
    }


def cfg_chain_analysis_edge() -> int:
    """Long edge of the analysis image in pixels, from chain.json."""
    return int(json.loads((SLIDERS_PATH.parent / "chain.json").read_text(encoding="utf-8"))["analysis"]["size"])


def summary(u: dict, sp: dict | None = None, lc: dict | None = None) -> dict:
    """A short list of numbers that identifies a set of uniforms; the check file stores it."""
    curve, chroma = u["u_curve"], u["u_chroma"]
    sp = sp or spatial({}, (4032, 3024))
    lc = lc or local({}, (4032, 3024))
    local_a = lc["groups"]["local"]
    return {
        "stages": int(u["u_stages"]), "blackPoint": float(u["u_blackPoint"]), "ev": float(u["u_ev"]),
        "brightness": float(u["u_brightness"]), "contrast": float(u["u_contrast"]),
        "saturation": float(u["u_saturation"]),
        "wbGain": [float(x) for x in u["u_wbGain"]], "vibrance": [float(x) for x in u["u_vibrance"]],
        "curveSum": [float(x) for x in curve.sum(axis=0)[:3]], "chromaSum": [float(x) for x in chroma.sum(axis=0)[:2]],
        "curveAt": [[float(x) for x in curve[i, :3]] for i in (3, 40, 64, 100, 126)],
        "chromaAt": [[float(x) for x in chroma[i, :2]] for i in (2, 10, 16, 24, 30)],
        "clipTo": [float(x) for x in np.asarray(u["u_clipTo"]).ravel()],
        "sharpness": [float(sp["u_amount"]), float(sp["u_limit"]), float(sp["u_sigma"])],
        "vignette": [float(sp["u_mode"]), float(sp["u_strength"]), float(sp["u_r0"]), float(sp["u_r1"])],
        "local": {
            "stages": [bool(lc["noise"]), bool(lc["local"]), bool(lc["definition"])], "preMargin": int(lc["preMargin"]),
            "noiseK": [float(x) for x in lc["u_k"]], "analysis": [int(x) for x in lc["analysis"]],
            "localA": [float(x) for x in local_a["u_A"]], "localK": [float(x) for x in local_a["u_K"]],
            "definitionK": float(lc["groups"]["definition"]["u_K"][0]), "definitionCap": float(lc["groups"]["definition"]["u_detailCap"]),
            "guide": [float(lc["groups"]["guide_local"]["u_sigma"]), float(lc["groups"]["guide_definition"]["u_sigma"])],
        },
    }


def check_cases() -> list[dict]:
    """Slider sets whose uniforms the check file stores: each slider at measured and interpolated values."""
    cases = [{"sliders": {}, "primaries": "srgb"}, {"sliders": {"exposure": 100}, "primaries": "p3"}]
    for key in KEYS:
        for value in (-100, -75, -25, 25, 50, 75, 100):
            cases.append({"sliders": {key: value}, "primaries": "srgb"})
    for key, values in (("sharpness", (10, 25, 50, 75, 100)), ("vignette", (-100, -75, -50, -25, -10, 10, 25, 50, 75, 100))):
        cases += [{"sliders": {key: value}, "primaries": "srgb"} for value in values]
    for key, values in (("shadows", (25, 50, 75, 100)), ("brilliance", (-100, -75, -50, -25, 25, 50, 75, 100)),
                        ("definition", (10, 25, 50, 75, 100)), ("noise", (10, 25, 50, 75, 100))):
        cases += [{"sliders": {key: value}, "primaries": "srgb"} for value in values]
    cases.append({"sliders": {"black_point": 20, "exposure": -20, "highlights": -60, "shadows": -40, "brightness": 30,
                              "contrast": 25, "warmth": 20, "tint": -10, "saturation": 15, "vibrance": 40,
                              "sharpness": 60, "vignette": -30, "brilliance": -40, "definition": 35, "noise": 45},
                  "primaries": "srgb"})
    return cases


def check_file() -> dict:
    """The content of bench/referenz/mapping-check.json; SliderMappingTest.kt reads the same file."""
    return {"comment": "Uniform summaries of slidermap.py, written by `referenz.py generate`; SliderMappingTest.kt "
                       "and bench/tests/test_slidermap.py compare their own mapping with them.",
            "cases": [{**c, "uniforms": summary(uniforms(c["sliders"], c["primaries"]), spatial(c["sliders"], (4032, 3024)),
                                                      local(c["sliders"], (4032, 3024)))}
                      for c in check_cases()]}
