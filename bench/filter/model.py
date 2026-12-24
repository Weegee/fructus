# SPDX-License-Identifier: GPL-3.0-or-later
"""The parametric look: parameter file, uniforms, Oklab helpers and the GPU job that renders it.

A look is a small JSON file (bench/filter/looks/NAME.json) for the shader bench/filter/look.frag. The shader
works on linear light like the passes of core/render, so it can move there unchanged. Images are numpy
arrays of shape (height, width, 4) with sRGB codes (uint8); row 0 is the top row.
"""

from __future__ import annotations

import json
import time
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

import fructus_render as fr
from local.gpu import Gpu, Tex

FILTER_DIR = Path(__file__).resolve().parent
SHADER_DIR = FILTER_DIR.parent.parent / "core" / "render" / "src" / "main" / "assets" / "shader"
LOOKS_DIR = SHADER_DIR / "looks"  # one JSON per look, read by the app and the bench
TONE_NODES = 33
SECTORS = 12
LUMA = (0.2126, 0.7152, 0.0722)
GRAIN_REFERENCE_EDGE = 4000  # grain cell and vignette scale are quoted for an output this long


class FilterGpu(Gpu):
    """The candidate runner; the filter shaders are the app's own (`app:look.frag`, `app:gym_finish.frag`)."""


# -- colour maths (float64, same formulas as the shaders) ---------------------------------------------------

_M1 = np.array([[0.4122214708, 0.5363325363, 0.0514459929],
                [0.2119034982, 0.6806995451, 0.1073969566],
                [0.0883024619, 0.2817188376, 0.6299787005]])
_M2 = np.array([[0.2104542553, 0.7936177850, -0.0040720468],
                [1.9779984951, -2.4285922050, 0.4505937099],
                [0.0259040371, 0.7827717662, -0.8086757660]])
_M1_INV = np.linalg.inv(_M1)
_M2_INV = np.linalg.inv(_M2)


def oklab(rgb: np.ndarray) -> np.ndarray:
    """Oklab (L, a, b) of linear sRGB; out-of-range values pass through the cube root."""
    return np.cbrt(np.asarray(rgb, np.float64) @ _M1.T) @ _M2.T


def from_oklab(lab: np.ndarray) -> np.ndarray:
    return ((np.asarray(lab, np.float64) @ _M2_INV.T) ** 3) @ _M1_INV.T


def srgb_to_linear(code: np.ndarray) -> np.ndarray:
    c = np.asarray(code, np.float64)
    return np.where(c <= 0.04045, c / 12.92, ((np.abs(c) + 0.055) / 1.055) ** 2.4)


def linear_to_srgb(lin: np.ndarray) -> np.ndarray:
    c = np.clip(np.asarray(lin, np.float64), 0.0, 1.0)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


def delta_e_ok(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Distance in Oklab times 100 between two arrays of linear sRGB triples."""
    return 100.0 * np.linalg.norm(oklab(a) - oklab(b), axis=-1)


# -- the look ---------------------------------------------------------------------------------------------

def _identity_tone() -> np.ndarray:
    return np.linspace(0.0, 1.0, TONE_NODES)


@dataclass
class Look:
    id: str
    number: int = 0                       # position in the list of looks on the sheets
    label: str = ""                       # working name on the sheets (German)
    origin: str = ""                      # where the numbers come from
    tone: np.ndarray = field(default_factory=_identity_tone)
    mixer: np.ndarray = field(default_factory=lambda: np.eye(3))
    chroma_by_lightness: np.ndarray = field(default_factory=lambda: np.ones(3))
    sector_chroma: np.ndarray = field(default_factory=lambda: np.ones(SECTORS))
    sector_hue: np.ndarray = field(default_factory=lambda: np.zeros(SECTORS))
    white_balance: np.ndarray = field(default_factory=lambda: np.zeros(2))
    shadow_tint: np.ndarray = field(default_factory=lambda: np.zeros(2))
    highlight_tint: np.ndarray = field(default_factory=lambda: np.zeros(2))
    fade: float = 0.0
    fade_color: np.ndarray = field(default_factory=lambda: np.ones(3))
    grain: float = 0.0
    grain_size: float = 1.5
    vignette: float = 0.0
    vignette_r0: float = 0.5
    vignette_r1: float = 1.0
    fit: dict = field(default_factory=dict)

    ARRAYS = {"tone": (TONE_NODES,), "mixer": (3, 3), "chroma_by_lightness": (3,), "sector_chroma": (SECTORS,),
              "sector_hue": (SECTORS,), "white_balance": (2,), "shadow_tint": (2,), "highlight_tint": (2,),
              "fade_color": (3,)}

    def copy(self) -> "Look":
        data = self.to_json()
        return Look.from_json(data)

    def to_json(self) -> dict:
        out: dict = {"id": self.id, "number": self.number, "label": self.label, "origin": self.origin}
        for key in self.ARRAYS:
            out[key] = np.round(np.asarray(getattr(self, key), np.float64), 5).tolist()
        for key in ("fade", "grain", "grain_size", "vignette", "vignette_r0", "vignette_r1"):
            out[key] = round(float(getattr(self, key)), 5)
        out["fit"] = self.fit
        return out

    @staticmethod
    def from_json(data: dict) -> "Look":
        look = Look(id=data["id"], number=int(data.get("number", 0)), label=data.get("label", ""), origin=data.get("origin", ""))
        for key, shape in Look.ARRAYS.items():
            if key in data:
                arr = np.asarray(data[key], np.float64)
                if arr.shape != shape:
                    raise ValueError(f"look {look.id}: {key} has shape {arr.shape}, expected {shape}")
                setattr(look, key, arr)
        for key in ("fade", "grain", "grain_size", "vignette", "vignette_r0", "vignette_r1"):
            if key in data:
                setattr(look, key, float(data[key]))
        look.fit = dict(data.get("fit", {}))
        return look

    @staticmethod
    def load(path: Path) -> "Look":
        return Look.from_json(json.loads(Path(path).read_text(encoding="utf-8")))

    def save(self, path: Path) -> None:
        Path(path).write_text(json.dumps(self.to_json(), indent=1, ensure_ascii=False) + "\n", encoding="utf-8")

    def uniforms(self, strength: float, full: tuple[int, int], origin: tuple[int, int] = (0, 0)) -> dict:
        """Uniforms of look.frag. strength is 0..100; full is the size of the whole source (w, h)."""
        scale = max(full) / GRAIN_REFERENCE_EDGE
        f = lambda v: tuple(float(x) for x in v)  # noqa: E731
        return {
            "u_mix0": f(self.mixer[0]), "u_mix1": f(self.mixer[1]), "u_mix2": f(self.mixer[2]),
            "u_tone": np.asarray(self.tone, np.float32), "u_chromaL": f(self.chroma_by_lightness),
            "u_sectorC": np.asarray(self.sector_chroma, np.float32), "u_sectorH": np.asarray(self.sector_hue, np.float32),
            "u_wb": f(self.white_balance), "u_shadowTint": f(self.shadow_tint), "u_highlightTint": f(self.highlight_tint),
            "u_fade": float(self.fade), "u_fadeColor": f(self.fade_color),
            "u_grain": float(self.grain), "u_grainSize": float(max(1.0, self.grain_size * scale)),
            "u_vigA": float(self.vignette), "u_vigR0": float(self.vignette_r0), "u_vigR1": float(self.vignette_r1),
            "u_srcSize": (int(full[0]), int(full[1])), "u_srcOrigin": (int(origin[0]), int(origin[1])),
            "u_blend": float(strength) / 100.0,
        }


def load_looks(directory: Path = LOOKS_DIR) -> list[Look]:
    """All looks of a folder (files with a `kind` are no looks: they hold the body filter and Bright) in the order of their number."""
    looks = [Look.load(p) for p in Path(directory).glob("*.json") if json.loads(p.read_text(encoding="utf-8")).get("kind") is None]
    return sorted(looks, key=lambda lk: lk.number)


# -- the GPU job --------------------------------------------------------------------------------------------

def rgba8(rgb: np.ndarray) -> np.ndarray:
    """(h, w, 3) uint8 to (h, w, 4) with opaque alpha."""
    if rgb.shape[2] == 4:
        return np.ascontiguousarray(rgb)
    return np.ascontiguousarray(np.dstack([rgb, np.full(rgb.shape[:2], 255, np.uint8)]))


@dataclass
class Rendered:
    rgba: np.ndarray  # (h, w, 4) uint8 sRGB
    ms: float         # GPU time of the look and the output pass (the linearize pass is a shared step)


class LookJob:
    """One source image on the GPU, linearized once; renders any look at any strength."""

    def __init__(self, gpu: FilterGpu, rgba: np.ndarray):
        self.gpu = gpu
        self.height, self.width = rgba.shape[:2]
        self.src = gpu.texture(self.width, self.height, "rgba8", rgba)
        self.lin = gpu.texture(self.width, self.height, "rgba16f", None, linear=True)
        gpu.draw("app:linearize.frag", self.lin, {"u_src": self.src}, u_transfer=0)

    def close(self) -> None:
        self.gpu.free(self.src, self.lin)

    def look(self, look: Look, strength: float = 100.0) -> Tex:
        """The look on linear light, RGBA16F; the caller frees it."""
        out = self.gpu.texture(self.width, self.height, "rgba16f")
        self.gpu.draw("app:look.frag", out, {"u_src": self.lin},
                      **look.uniforms(strength, (self.width, self.height)))
        return out

    def to_srgb(self, lin: Tex, dither: float = 0.0) -> np.ndarray:
        """The app's output pass (gamut fit, sRGB curve, 8 bit) and a read-back."""
        out = self.gpu.texture(self.width, self.height, "rgba8")
        self.gpu.draw("app:output.frag", out, {"u_src": lin}, u_transfer=0, u_luma=LUMA,
                      u_origin=(0, 0), u_ditherAmount=float(dither))
        rgba = self.gpu.read(out)
        self.gpu.free(out)
        return rgba

    def render(self, look: Look, strength: float = 100.0) -> Rendered:
        g = self.gpu
        g.finish()
        start = time.perf_counter()
        lin = self.look(look, strength)
        out = g.texture(self.width, self.height, "rgba8")
        g.draw("app:output.frag", out, {"u_src": lin}, u_transfer=0, u_luma=LUMA, u_origin=(0, 0), u_ditherAmount=0.0)
        g.finish()
        ms = (time.perf_counter() - start) * 1000
        g.free(lin)
        rgba = g.read(out)
        g.free(out)
        return Rendered(rgba, ms)


# -- evaluating a look on the 33 x 33 x 33 node grid ------------------------------------------------------

NODES = 33


def node_codes() -> np.ndarray:
    """The sRGB codes of the nodes, shape (33, 33, 33, 3) indexed [b, g, r] like the tables."""
    k = np.arange(NODES) / (NODES - 1)
    b, g, r = np.meshgrid(k, k, k, indexing="ij")
    return np.stack([r, g, b], axis=-1)


def node_linear() -> np.ndarray:
    return srgb_to_linear(node_codes())


class NodeEvaluator:
    """Runs look.frag on the node grid as a 33 x 1089 float image and returns linear RGB, unclipped."""

    def __init__(self, gpu: FilterGpu):
        self.gpu = gpu
        lin = node_linear().reshape(NODES * NODES, NODES, 3).astype(np.float32)
        data = np.concatenate([lin, np.ones((NODES * NODES, NODES, 1), np.float32)], axis=2)
        self.src = gpu.texture(NODES, NODES * NODES, "rgba32f", data)
        self.out = gpu.texture(NODES, NODES * NODES, "rgba32f")

    def __call__(self, look: Look, strength: float = 100.0) -> np.ndarray:
        self.gpu.draw("app:look.frag", self.out, {"u_src": self.src},
                      **look.uniforms(strength, (NODES, NODES * NODES)))
        return self.gpu.read(self.out)[..., :3].reshape(NODES, NODES, NODES, 3).astype(np.float64)

    def close(self) -> None:
        self.gpu.free(self.src, self.out)
