# SPDX-License-Identifier: GPL-3.0-or-later
"""Measures of an Auto result: clipped highlights, bright end of the luminance, and the distance to a reference."""

from __future__ import annotations

import shutil
import subprocess
from pathlib import Path

import numpy as np

from auto.colour import delta_e2000, lin_to_xyz, xyz_to_lab

LUMA = {"srgb": (0.2126, 0.7152, 0.0722), "p3": (0.2290, 0.6917, 0.0793)}  # as fructus_render.LUMA
CLIP_CODE = 250


def encode_codes(lin: np.ndarray) -> np.ndarray:
    """Linear values to 8-bit codes through the sRGB curve (sRGB and Display P3 share it); clipped to 0..1 first."""
    v = np.clip(np.asarray(lin, np.float64), 0.0, 1.0)
    enc = np.where(v <= 0.0031308, v * 12.92, 1.055 * np.power(v, 1 / 2.4) - 0.055)
    return np.rint(enc * 255).astype(np.uint8)


def clipped_share(lin: np.ndarray, primaries: str, code: int = CLIP_CODE) -> float:
    """Share of pixels whose largest channel reaches `code` once encoded in their own primaries."""
    del primaries  # both working spaces encode with the sRGB curve; kept for a uniform signature
    codes = encode_codes(np.asarray(lin)[..., :3])
    return float(np.mean(codes.max(axis=-1) >= code))


def luminance(lin: np.ndarray, primaries: str) -> np.ndarray:
    return np.asarray(lin, np.float64)[..., :3] @ np.array(LUMA[primaries])


def p99_luminance(lin: np.ndarray, primaries: str) -> float:
    """The 99th percentile of the linear luminance."""
    return float(np.percentile(luminance(lin, primaries), 99))


def delta_e(lin_a: np.ndarray, prim_a: str, lin_b: np.ndarray, prim_b: str) -> dict[str, float]:
    """CIEDE2000 per pixel between two linear images of the same size: mean and 95th percentile.

    Values are clipped to 0..1 first, as a display shows them."""
    if lin_a.shape[:2] != lin_b.shape[:2]:
        raise ValueError(f"sizes differ: {lin_a.shape[:2]} and {lin_b.shape[:2]}")
    lab_a = xyz_to_lab(lin_to_xyz(np.clip(lin_a[..., :3], 0, 1), prim_a))
    lab_b = xyz_to_lab(lin_to_xyz(np.clip(lin_b[..., :3], 0, 1), prim_b))
    d = delta_e2000(lab_a, lab_b)
    return {"mean": float(d.mean()), "p95": float(np.percentile(d, 95))}


def ssimulacra2(path_a: Path, path_b: Path) -> float | None:
    """SSIMULACRA2 score of `path_b` against `path_a`; None when the program `ssimulacra2` is not installed."""
    exe = shutil.which("ssimulacra2")
    if exe is None:
        return None
    out = subprocess.run([exe, str(path_a), str(path_b)], capture_output=True, text=True, check=True,
                         stdin=subprocess.DEVNULL, timeout=300)
    return float(out.stdout.split()[-1])
