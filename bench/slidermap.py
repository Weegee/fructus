# SPDX-License-Identifier: GPL-3.0-or-later
"""Slider values to shader uniforms; the Python twin of SliderMapping.kt in core/render.

Both read core/render/src/main/assets/shader/sliders.json. `bench/tests/test_slidermap.py` and
SliderMappingTest.kt check them against the same values in bench/referenz/mapping-check.json.
Slider keys are those of the app (`Adjustment.key`): exposure, black_point, brightness, contrast,
highlights, shadows, saturation, vibrance, warmth, tint; values are whole numbers, -100 to 100.
"""

from __future__ import annotations

import json
from pathlib import Path

import numpy as np

SLIDERS_PATH = Path(__file__).resolve().parent.parent / "core" / "render" / "src" / "main" / "assets" / "shader" / "sliders.json"
KEYS = ("exposure", "black_point", "brightness", "contrast", "highlights", "shadows",
        "saturation", "vibrance", "warmth", "tint")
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

    Missing sliders count as 0. Shadows above 0 is local and sets nothing here.
    """
    cfg = cfg or load()
    unknown = set(sliders) - set(KEYS)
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


def summary(u: dict) -> dict:
    """A short list of numbers that identifies a set of uniforms; the check file stores it."""
    curve, chroma = u["u_curve"], u["u_chroma"]
    return {
        "stages": int(u["u_stages"]), "blackPoint": float(u["u_blackPoint"]), "ev": float(u["u_ev"]),
        "brightness": float(u["u_brightness"]), "contrast": float(u["u_contrast"]),
        "saturation": float(u["u_saturation"]),
        "wbGain": [float(x) for x in u["u_wbGain"]], "vibrance": [float(x) for x in u["u_vibrance"]],
        "curveSum": [float(x) for x in curve.sum(axis=0)[:3]], "chromaSum": [float(x) for x in chroma.sum(axis=0)[:2]],
        "curveAt": [[float(x) for x in curve[i, :3]] for i in (3, 40, 64, 100, 126)],
        "chromaAt": [[float(x) for x in chroma[i, :2]] for i in (2, 10, 16, 24, 30)],
        "clipTo": [float(x) for x in np.asarray(u["u_clipTo"]).ravel()],
    }


def check_cases() -> list[dict]:
    """Slider sets whose uniforms the check file stores: each slider at measured and interpolated values."""
    cases = [{"sliders": {}, "primaries": "srgb"}, {"sliders": {"exposure": 100}, "primaries": "p3"}]
    for key in KEYS:
        for value in (-100, -75, -25, 25, 50, 75, 100):
            cases.append({"sliders": {key: value}, "primaries": "srgb"})
    cases.append({"sliders": {"black_point": 20, "exposure": -20, "highlights": -60, "shadows": -40, "brightness": 30,
                              "contrast": 25, "warmth": 20, "tint": -10, "saturation": 15, "vibrance": 40},
                  "primaries": "srgb"})
    return cases


def check_file() -> dict:
    """The content of bench/referenz/mapping-check.json; SliderMappingTest.kt reads the same file."""
    return {"comment": "Uniform summaries of slidermap.py, written by `referenz.py generate`; SliderMappingTest.kt "
                       "and bench/tests/test_slidermap.py compare their own mapping with them.",
            "cases": [{**c, "uniforms": summary(uniforms(c["sliders"], c["primaries"]))} for c in check_cases()]}
