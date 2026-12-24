# SPDX-License-Identifier: GPL-3.0-or-later
"""Filter key and strength to shader numbers: the Python twin of FilterCatalog.kt (core/render).

The looks and the body filter live in `core/render/src/main/assets/shader/looks/KEY.json`, one file each, read by
the app and by this bench. A look runs `look.frag` (group `look`); the body filter ("athletic", `kind: gym`) runs
the passes named `gym_*` in chain.json with the groups `gym_noise`, `gym_local`, `gym_sharpen`, `gym_finish` and the
guide group `guide_gym`. Strength is 0 to 100; a strength of 0 or an unknown key runs nothing.

A file may also hold a block `model`: slider values that the filter computes for each photo (automap.filter_values).
Scaled by the strength they take the place of what Auto set, and the person's sliders come on top (`effective`; in the
app FilterModel.kt and RenderMapping.kt). A file of `kind: model` ("bright") has only that block and runs no pass.
"""

from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np

SHADER_DIR = Path(__file__).resolve().parent.parent / "core" / "render" / "src" / "main" / "assets" / "shader"
LOOKS_DIR = SHADER_DIR / "looks"
GRAIN_REFERENCE_EDGE = 4000   # grain cell is quoted for a source this long (long edge)
SHARPEN_REFERENCE_EDGE = 4032  # sigma of the Gym sharpening is quoted for a source this long
NODES = 8


def keys() -> list[str]:
    """The keys in the order of the strip (the number in the file)."""
    files = [json.loads(p.read_text(encoding="utf-8")) for p in LOOKS_DIR.glob("*.json")]
    return [d["id"] for d in sorted(files, key=lambda d: d["number"])]


def load_file(key: str) -> dict:
    return json.loads((LOOKS_DIR / f"{key}.json").read_text(encoding="utf-8"))


def model(key: str | None) -> dict | None:
    """The block `model` of a filter's file, or None when the key is unknown or the filter has none."""
    if not key or not (LOOKS_DIR / f"{key}.json").is_file():
        return None
    return load_file(key).get("model")


def scaled(value: int, strength: int) -> int:
    """A computed slider value at a strength of 0 to 100: floor(x + 0.5), the same in Kotlin."""
    return math.floor(value * strength / 100 + 0.5)


def effective(current: dict, values: dict, strength: int, auto: dict | None = None) -> dict:
    """The sliders the renderer runs, each held to its range: the person's values, plus those of the filter at
    `strength`, plus what is left of those Auto set (`auto`): all of it at 0, none at 100."""
    from automap import RANGES
    auto = auto or {}
    out = dict(current)
    for key in (*values, *(k for k in auto if k not in values)):
        lo, hi = RANGES[key]
        rest = auto.get(key, 0) - scaled(auto.get(key, 0), strength)
        out[key] = min(hi, max(lo, out.get(key, 0) + rest + scaled(values.get(key, 0), strength)))
    return {k: v for k, v in out.items() if v}


def none() -> dict:
    return {"look": False, "gym": False, "margin": 0, "groups": {}}


def uniforms(key: str | None, strength: float, source: tuple[int, int], analysis: tuple[int, int]) -> dict:
    """Which filter stage runs, the margin it needs before the geometry and the uniforms of its groups.

    `source` is the size of the whole source (w, h), `analysis` the size of the analysis image the guide comes from."""
    if not key or strength <= 0 or not (LOOKS_DIR / f"{key}.json").is_file():
        return none()
    data = load_file(key)
    if data.get("kind") == "model":
        return none()
    if data.get("kind") == "gym":
        return _gym(data["params"], float(strength) / 100.0, source, analysis)
    from filter.model import Look
    look = Look.from_json(data)
    groups = {k: v for k, v in look.uniforms(strength, source).items() if k not in ("u_srcSize", "u_srcOrigin")}
    return {"look": True, "gym": False, "margin": 0, "groups": {"look": groups}}


def noise_margin() -> int:
    import slidermap
    return int(json.loads(slidermap.SLIDERS_PATH.read_text(encoding="utf-8"))["local"]["noise"]["margin"])


def sharpen_sigma(source: tuple[int, int], p: dict) -> float:
    return max(0.4, p["sharpen_sigma_4032"] * max(source) / SHARPEN_REFERENCE_EDGE)


def _gym(p: dict, t: float, source: tuple[int, int], analysis: tuple[int, int]) -> dict:
    f = lambda v: tuple(float(x) for x in v)  # noqa: E731
    sigma = sharpen_sigma(source, p)
    guide_sigma = p["guide_sigma"] * max(analysis) / math.sqrt(2.0)
    return {
        "look": False, "gym": True,
        "margin": noise_margin() + math.ceil(3.0 * sigma) + 1,
        "groups": {
            "gym_noise": {"u_k": (float(p["denoise"] * t), 0.0, 0.0)},
            "gym_local": {"u_A": t * np.array(p["shadow_offset"], np.float32) / 255.0,
                          "u_K": 1.0 + t * np.array(p["local_gain"], np.float32), "u_detailCap": 0.0},
            "gym_sharpen": {"u_amount": float(p["sharpen_amount"] * t), "u_limit": float(p["sharpen_limit"] / 255.0),
                            "u_sigma": float(sigma), "u_threshold": float(p["sharpen_threshold"] / 255.0)},
            "gym_finish": {
                "u_localShare": float(p["local_share"]), "u_skinKeep": float(p["skin_keep"]), "u_flushKeep": float(p["flush_keep"]),
                "u_skinHue": float(p["skin_hue"]), "u_skinWarm": float(p["skin_warm"] * t), "u_warmTarget": float(p["skin_target"]),
                "u_warmRamp": f(p["skin_ramp"]), "u_hueMax": float(p["skin_hue_max"]),
                "u_skinDark": float(p["skin_dark"] * t), "u_skinChroma": float(1.0 + (p["skin_chroma"] - 1.0) * t),
                "u_darkChroma": float(1.0 + (p["dark_chroma"] - 1.0) * t), "u_chromaGain": float(1.0 + (p["chroma"] - 1.0) * t),
                "u_shadowTint": tuple(float(v) * t for v in p["shadow_tint"]),
                "u_highlightTint": tuple(float(v) * t for v in p["highlight_tint"]),
                "u_vigA": float(p["vignette"] * t), "u_vigR0": float(p["vignette_r0"]), "u_vigR1": float(p["vignette_r1"]),
            },
            "guide_gym": {"u_radius": max(1, math.ceil(3.0 * guide_sigma)), "u_sigma": float(guide_sigma),
                          "u_eps": float(p["guide_edge"] ** 2)},
        },
    }


CHECK_CASES = (("strong", 100, (4032, 3024)), ("sunny", 35, (2048, 1536)), ("analog", 100, (4000, 3000)),
               ("athletic", 100, (4032, 3024)), ("athletic", 30, (2048, 1536)), ("bright", 100, (4032, 3024)), ("retro", 0, (4032, 3024)),
               ("unknown", 100, (4032, 3024)))


def analysis_size(source: tuple[int, int]) -> tuple[int, int]:
    """Size of the analysis image: the source averaged to the long edge named in chain.json."""
    import slidermap
    scale = min(1.0, slidermap.cfg_chain_analysis_edge() / max(source))
    return max(1, round(source[0] * scale)), max(1, round(source[1] * scale))


def _flat(value) -> list[float]:
    return [float(x) for x in np.asarray(value, np.float64).ravel()]


def check_file() -> dict:
    """The content of bench/reference/filter-check.json; FilterCatalogTest.kt reads the same file."""
    cases = []
    for key, strength, source in CHECK_CASES:
        analysis = analysis_size(source)
        u = uniforms(key, strength, source, analysis)
        cases.append({"key": key, "strength": strength, "source": list(source), "analysis": list(analysis),
                      "look": u["look"], "gym": u["gym"], "margin": u["margin"],
                      "groups": {g: {n: _flat(v) for n, v in sorted(vals.items())} for g, vals in sorted(u["groups"].items())}})
    return {"comment": "Filter uniforms of bench/filtermap.py, written by `reference.py generate`; FilterCatalogTest.kt and "
                       "bench/tests/test_filter.py compare their own mapping with them.", "cases": cases}
