# SPDX-License-Identifier: GPL-3.0-or-later
"""Starting targets for looks from CSS recipes: filter functions and colour layers on sRGB codes.

The recipe values for some looks are the numbers of CSSgram (MIT licence, Copyright (c) 2015 Una Kravets,
see CSSGRAM-LICENSE.md): fan approximations written as CSS filter functions and blend layers, not
per-channel curves. This module evaluates such a recipe on the 33 x 33 x 33 node grid and returns the
result in linear light, the target the look model is fitted to. Layers are drawn in the order of the
recipe, then the filter functions run on the result (the browser applies a filter to the element with
its overlays). Gradients are not point operations; a recipe carries their vignette part separately.

Recipe form (bench/filter/css_recipes.json, one entry per look id):
  {"layers": [{"color": [r, g, b], "alpha": 0.2, "blend": "overlay"}],
   "filters": [["contrast", 1.2], ["saturate", 1.35]]}
"""

from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from .model import FILTER_DIR, node_codes, srgb_to_linear

RECIPES = FILTER_DIR / "css_recipes.json"
LUMA = np.array([0.2126, 0.7152, 0.0722])
SEPIA = np.array([[0.393, 0.769, 0.189], [0.349, 0.686, 0.168], [0.272, 0.534, 0.131]])


def _matrix(m: np.ndarray, c: np.ndarray) -> np.ndarray:
    return c @ m.T


def grayscale(c: np.ndarray, a: float) -> np.ndarray:
    a = 1.0 - min(max(a, 0.0), 1.0)
    m = np.array([[0.2126 + 0.7874 * a, 0.7152 - 0.7152 * a, 0.0722 - 0.0722 * a],
                  [0.2126 - 0.2126 * a, 0.7152 + 0.2848 * a, 0.0722 - 0.0722 * a],
                  [0.2126 - 0.2126 * a, 0.7152 - 0.7152 * a, 0.0722 + 0.9278 * a]])
    return _matrix(m, c)


def sepia(c: np.ndarray, a: float) -> np.ndarray:
    a = min(max(a, 0.0), 1.0)
    return _matrix((1 - a) * np.eye(3) + a * SEPIA, c)


def saturate(c: np.ndarray, s: float) -> np.ndarray:
    m = np.array([[0.213 + 0.787 * s, 0.715 - 0.715 * s, 0.072 - 0.072 * s],
                  [0.213 - 0.213 * s, 0.715 + 0.285 * s, 0.072 - 0.072 * s],
                  [0.213 - 0.213 * s, 0.715 - 0.715 * s, 0.072 + 0.928 * s]])
    return _matrix(m, c)


def hue_rotate(c: np.ndarray, degrees: float) -> np.ndarray:
    cs, sn = np.cos(np.radians(degrees)), np.sin(np.radians(degrees))
    m = np.array([[0.213 + cs * 0.787 - sn * 0.213, 0.715 - cs * 0.715 - sn * 0.715, 0.072 - cs * 0.072 + sn * 0.928],
                  [0.213 - cs * 0.213 + sn * 0.143, 0.715 + cs * 0.285 + sn * 0.140, 0.072 - cs * 0.072 - sn * 0.283],
                  [0.213 - cs * 0.213 - sn * 0.787, 0.715 - cs * 0.715 + sn * 0.715, 0.072 + cs * 0.928 + sn * 0.072]])
    return _matrix(m, c)


def contrast(c: np.ndarray, k: float) -> np.ndarray:
    return k * c + (1 - k) / 2


def brightness(c: np.ndarray, k: float) -> np.ndarray:
    return k * c


FILTERS = {"grayscale": grayscale, "sepia": sepia, "saturate": saturate, "hue-rotate": hue_rotate,
           "contrast": contrast, "brightness": brightness}


def _soft_light(cb: np.ndarray, cs: np.ndarray) -> np.ndarray:
    d = np.where(cb <= 0.25, ((16 * cb - 12) * cb + 4) * cb, np.sqrt(cb))
    return np.where(cs <= 0.5, cb - (1 - 2 * cs) * cb * (1 - cb), cb + (2 * cs - 1) * (d - cb))


def _overlay(cb: np.ndarray, cs: np.ndarray) -> np.ndarray:
    return np.where(cb <= 0.5, 2 * cb * cs, 1 - 2 * (1 - cb) * (1 - cs))


def _dodge(cb: np.ndarray, cs: np.ndarray) -> np.ndarray:
    with np.errstate(divide="ignore", invalid="ignore"):
        return np.where(cb <= 0, 0.0, np.where(cs >= 1, 1.0, np.minimum(1.0, cb / (1 - cs))))


BLEND = {"overlay": _overlay, "soft-light": _soft_light, "exclusion": lambda cb, cs: cb + cs - 2 * cb * cs,
         "color-dodge": _dodge, "darken": np.minimum, "lighten": np.maximum, "multiply": lambda cb, cs: cb * cs,
         "screen": lambda cb, cs: cb + cs - cb * cs}


def apply_recipe(codes: np.ndarray, recipe: dict) -> np.ndarray:
    """sRGB codes (..., 3) in 0..1 through the layers and the filter functions; the result is clipped."""
    c = np.asarray(codes, np.float64)
    for layer in recipe.get("layers", []):
        cs = np.asarray(layer["color"], np.float64) / 255.0
        a = float(layer.get("alpha", 1.0)) * float(layer.get("opacity", 1.0))
        c = (1 - a) * c + a * np.clip(BLEND[layer["blend"]](c, cs), 0.0, 1.0)
    for name, value in recipe.get("filters", []):
        c = np.clip(FILTERS[name](c, float(value)), 0.0, 1.0)
    return c


def load_recipes(path: Path = RECIPES) -> dict:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    return {k: v for k, v in data.items() if not k.startswith("_")}


def css_target(recipe: dict) -> np.ndarray:
    """The recipe on the node grid in linear sRGB, shape (33, 33, 33, 3) indexed [b, g, r]."""
    return srgb_to_linear(apply_recipe(node_codes(), recipe))
