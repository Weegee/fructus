# SPDX-License-Identifier: GPL-3.0-or-later
"""Fits the parameters of a look to a target table of 33 x 33 x 33 nodes (linear sRGB, indexed [b, g, r]).

The model is the shader itself (look.frag, run on the node grid), so the fitted numbers are what the app
will run. Levenberg-Marquardt with a finite-difference Jacobian; the error is the distance in Oklab
times 100 (dE_ok x 100) over the whole cube, before the output pass fits colours into the sRGB range.
Stages add parameters in the order of the evaluation in measurements-evidence.md: tone curve, chroma gain and
white balance; then chroma per hue sector; then hue shift per sector and split toning; then the mixer.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Callable

import numpy as np

from .model import NODES, Look, NodeEvaluator, TONE_NODES, SECTORS, node_linear, oklab

# parameter group: (finite-difference step, stage that frees it for a colour look)
GROUPS = ("tone", "chroma", "sector_c", "sector_h", "wb", "tints", "mixer", "mixer_row")
STAGES_COLOUR = (("tone", "chroma", "wb"), ("sector_c",), ("sector_h", "tints"), ("mixer",),
                 ("tone", "chroma", "wb", "sector_c", "sector_h", "tints", "mixer"))
STAGES_MONO = (("tone",), ("mixer_row",), ("tone", "mixer_row"))


def _size(group: str) -> int:
    return {"tone": TONE_NODES, "chroma": 3, "sector_c": SECTORS, "sector_h": SECTORS, "wb": 2, "tints": 4,
            "mixer": 9, "mixer_row": 3}[group]


def _step(group: str) -> float:
    return 0.5 if group == "sector_h" else 2e-3


def pack(look: Look, groups: tuple[str, ...]) -> np.ndarray:
    parts = []
    for g in groups:
        parts.append({"tone": look.tone, "chroma": look.chroma_by_lightness, "sector_c": look.sector_chroma,
                      "sector_h": look.sector_hue, "wb": look.white_balance,
                      "tints": np.concatenate([look.shadow_tint, look.highlight_tint]),
                      "mixer": look.mixer.ravel(), "mixer_row": look.mixer[0]}[g])
    return np.concatenate(parts).astype(np.float64)


def steps(groups: tuple[str, ...]) -> np.ndarray:
    return np.concatenate([np.full(_size(g), _step(g)) for g in groups])


def unpack(look: Look, groups: tuple[str, ...], x: np.ndarray) -> Look:
    out = look.copy()
    i = 0
    for g in groups:
        v = x[i:i + _size(g)]
        i += _size(g)
        if g == "tone":
            out.tone = v.copy()
        elif g == "chroma":
            out.chroma_by_lightness = v.copy()
        elif g == "sector_c":
            out.sector_chroma = v.copy()
        elif g == "sector_h":
            out.sector_hue = v.copy()
        elif g == "wb":
            out.white_balance = v.copy()
        elif g == "tints":
            out.shadow_tint, out.highlight_tint = v[:2].copy(), v[2:].copy()
        elif g == "mixer":
            out.mixer = v.reshape(3, 3).copy()
        elif g == "mixer_row":
            out.mixer = np.tile(v, (3, 1))
    return out


def regularization(look: Look, mono: bool) -> np.ndarray:
    """Small residuals that keep the fit smooth where the data says little."""
    t = look.tone
    parts = [8.0 * (t[:-2] - 2 * t[1:-1] + t[2:])]
    if not mono:
        c, h = look.sector_chroma, look.sector_hue
        parts += [0.02 * (c - np.roll(c, 1)), 0.003 * (c - 1.0), 0.0004 * (h - np.roll(h, 1)), 0.0003 * h,
                  0.5 * (look.mixer.sum(axis=1) - 1.0), 0.01 * (look.mixer - np.eye(3)).ravel()]
    else:
        parts += [0.5 * (look.mixer.sum(axis=1) - 1.0)]
    return np.concatenate(parts)


def initial_tone(target: np.ndarray, mixer: np.ndarray | None = None) -> np.ndarray:
    """Tone curve from the grey diagonal: Oklab L of the target against Oklab L of the input, on 33 nodes."""
    lin = node_linear()
    diag = np.arange(NODES)
    l_in = oklab(lin[diag, diag, diag])[:, 0]
    l_out = oklab(target[diag, diag, diag])[:, 0]
    return np.interp(np.linspace(0, 1, TONE_NODES), l_in, l_out)


def errors(evaluator: NodeEvaluator, look: Look, target: np.ndarray) -> np.ndarray:
    """dE_ok x 100 per node, shape (33, 33, 33)."""
    return 100.0 * np.linalg.norm(oklab(evaluator(look)) - oklab(target), axis=-1)


def summary(err: np.ndarray) -> dict:
    return {"mean": round(float(err.mean()), 3), "p95": round(float(np.percentile(err, 95)), 3),
            "max": round(float(err.max()), 3)}


@dataclass
class Result:
    look: Look
    stage_means: list[float]


def levenberg(fun: Callable[[np.ndarray], np.ndarray], x0: np.ndarray, h: np.ndarray, iterations: int = 25,
              lam: float = 1e-2) -> np.ndarray:
    x = x0.copy()
    r = fun(x)
    cost = float(r @ r)
    for _ in range(iterations):
        jac = np.empty((r.size, x.size))
        for i in range(x.size):
            xi = x.copy()
            xi[i] += h[i]
            jac[:, i] = (fun(xi) - r) / h[i]
        a, g = jac.T @ jac, jac.T @ r
        accepted = False
        while lam < 1e8:
            dx = np.linalg.solve(a + lam * np.diag(np.diag(a) + 1e-9), -g)
            r2 = fun(x + dx)
            c2 = float(r2 @ r2)
            if c2 < cost:
                gain = cost - c2
                x, r, cost, accepted = x + dx, r2, c2, True
                lam = max(lam / 3.0, 1e-9)
                break
            lam *= 4.0
        if not accepted or gain < 1e-5 * cost:
            break
    return x


def fit_look(evaluator: NodeEvaluator, start: Look, target: np.ndarray, mono: bool = False, iterations: int = 40,
             log: Callable[[str], None] | None = None) -> Result:
    """Fits `start` to `target`; mono looks have a mixer of three equal rows and no chroma."""
    look = start.copy()
    look.tone = initial_tone(target)
    if mono:
        look.sector_chroma = np.zeros(SECTORS)
        look.chroma_by_lightness = np.ones(3)
        look.mixer = np.tile(look.mixer[0] if look.mixer[0].sum() > 0 else np.array([0.2126, 0.7152, 0.0722]), (3, 1))
    target_lab = oklab(target).ravel()
    means: list[float] = []
    for stage in (STAGES_MONO if mono else STAGES_COLOUR):
        def fun(x: np.ndarray, groups=stage, base=look) -> np.ndarray:
            cand = unpack(base, groups, x)
            return np.concatenate([oklab(evaluator(cand)).ravel() - target_lab, regularization(cand, mono)])
        x = levenberg(fun, pack(look, stage), steps(stage), iterations)
        look = unpack(look, stage, x)
        mean = float(errors(evaluator, look, target).mean())
        means.append(round(mean, 3))
        if log:
            log(f"  stage {'+'.join(stage)}: mean {mean:.3f}")
    return Result(look, means)
