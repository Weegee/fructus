# SPDX-License-Identifier: GPL-3.0-or-later
"""Linear RGB to CIE XYZ and CIELAB (D65), and the colour difference CIEDE2000.

CIEDE2000 follows Sharma, Wu and Dalal (2005), "The CIEDE2000 colour-difference formula: implementation notes,
supplementary test data, and mathematical observations"; the tests check it against their test data.
"""

from __future__ import annotations

import numpy as np

from measurements.analysis import _rgb_to_xyz

MATRICES = {"srgb": _rgb_to_xyz("sRGB"), "p3": _rgb_to_xyz("Display P3")}
WHITE_D65 = MATRICES["srgb"].sum(axis=1)  # XYZ of RGB (1, 1, 1), Y = 1


def lin_to_xyz(lin: np.ndarray, primaries: str) -> np.ndarray:
    """Linear RGB (..., 3) in `primaries` ("srgb" or "p3") to XYZ with Y = 1 for white."""
    return np.asarray(lin, np.float64)[..., :3] @ MATRICES[primaries].T


def xyz_to_lab(xyz: np.ndarray) -> np.ndarray:
    """XYZ (..., 3) to CIELAB with the D65 white point."""
    t = np.asarray(xyz, np.float64) / WHITE_D65
    eps, kappa = 216 / 24389, 24389 / 27
    f = np.where(t > eps, np.cbrt(t), (kappa * t + 16) / 116)
    return np.stack([116 * f[..., 1] - 16, 500 * (f[..., 0] - f[..., 1]), 200 * (f[..., 1] - f[..., 2])], axis=-1)


def delta_e2000(lab1: np.ndarray, lab2: np.ndarray) -> np.ndarray:
    """CIEDE2000 between two arrays of CIELAB values (..., 3), with kL = kC = kH = 1."""
    lab1, lab2 = np.asarray(lab1, np.float64), np.asarray(lab2, np.float64)
    l1, a1, b1 = lab1[..., 0], lab1[..., 1], lab1[..., 2]
    l2, a2, b2 = lab2[..., 0], lab2[..., 1], lab2[..., 2]
    c_mean = (np.hypot(a1, b1) + np.hypot(a2, b2)) / 2
    g = 0.5 * (1 - np.sqrt(c_mean ** 7 / (c_mean ** 7 + 25.0 ** 7)))
    a1p, a2p = (1 + g) * a1, (1 + g) * a2
    c1p, c2p = np.hypot(a1p, b1), np.hypot(a2p, b2)
    h1p = np.where((a1p == 0) & (b1 == 0), 0.0, np.degrees(np.arctan2(b1, a1p)) % 360)
    h2p = np.where((a2p == 0) & (b2 == 0), 0.0, np.degrees(np.arctan2(b2, a2p)) % 360)
    dl = l2 - l1
    dc = c2p - c1p
    product = c1p * c2p
    dh = h2p - h1p
    dh = np.where(dh > 180, dh - 360, np.where(dh < -180, dh + 360, dh))
    dh = np.where(product == 0, 0.0, dh)
    dhh = 2 * np.sqrt(product) * np.sin(np.radians(dh / 2))
    lp = (l1 + l2) / 2
    cp = (c1p + c2p) / 2
    hsum = h1p + h2p
    hp = np.where(np.abs(h1p - h2p) <= 180, hsum / 2, np.where(hsum < 360, (hsum + 360) / 2, (hsum - 360) / 2))
    hp = np.where(product == 0, hsum, hp)
    t = (1 - 0.17 * np.cos(np.radians(hp - 30)) + 0.24 * np.cos(np.radians(2 * hp))
         + 0.32 * np.cos(np.radians(3 * hp + 6)) - 0.20 * np.cos(np.radians(4 * hp - 63)))
    d_theta = 30 * np.exp(-(((hp - 275) / 25) ** 2))
    rc = 2 * np.sqrt(cp ** 7 / (cp ** 7 + 25.0 ** 7))
    sl = 1 + 0.015 * (lp - 50) ** 2 / np.sqrt(20 + (lp - 50) ** 2)
    sc = 1 + 0.045 * cp
    sh = 1 + 0.015 * cp * t
    rt = -np.sin(np.radians(2 * d_theta)) * rc
    return np.sqrt((dl / sl) ** 2 + (dc / sc) ** 2 + (dhh / sh) ** 2 + rt * (dc / sc) * (dhh / sh))
