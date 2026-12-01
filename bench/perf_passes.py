#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Times the passes of the render chain on this machine's GPU (Mesa), for a 1536 x 2048 preview.

The absolute numbers belong to this GPU, not to the phone: read the shares per pass and per stage,
not the milliseconds. Each draw is followed by glFinish, so the times add up to more than one render.

usage: perf_passes.py [STAGE ...]   STAGE is tone, noise, local, definition, sharpness, vignette or all
"""

from __future__ import annotations

import sys
import time
from collections import defaultdict

import numpy as np
from OpenGL import GLES3 as gl

import fructus_render as fr

WIDTH, HEIGHT = 1536, 2048
STAGES = {
    "tone": {"exposure": 40, "contrast": 20, "saturation": 15, "highlights": -30},
    "noise": {"noise": 60},
    "local": {"brilliance": 50, "shadows": 40},
    "definition": {"definition": 50},
    "sharpness": {"sharpness": 50},
    "vignette": {"vignette": -40},
}


def run(names: list[str]) -> None:
    rng = np.random.default_rng(1)
    img = np.zeros((HEIGHT, WIDTH, 4), np.uint8)
    yy, xx = np.mgrid[0:HEIGHT, 0:WIDTH]
    img[..., 0] = xx * 255 // WIDTH
    img[..., 1] = yy * 255 // HEIGHT
    img[..., 2] = rng.integers(0, 255, (HEIGHT, WIDTH))
    img[..., 3] = 255
    r = fr.Renderer()
    names_of = {p: n for n, p in r.passes}
    totals: dict[str, float] = defaultdict(float)
    original = r._draw

    def timed(program, inputs, width, height, target, uniforms):
        t = time.perf_counter()
        original(program, inputs, width, height, target, uniforms)
        gl.glFinish()
        totals[names_of.get(program, str(program))] += time.perf_counter() - t

    r._draw = timed
    for stage in names:
        sliders = STAGES[stage] if stage != "all" else {k: v for s in STAGES.values() for k, v in s.items()}
        params = fr.Params(sliders=sliders, primaries="p3")
        r.render(img, params)  # warm up: compiles, allocates
        totals.clear()
        reps = 5
        wall = []
        for _ in range(reps):
            t = time.perf_counter()
            r.render(img, params)
            wall.append(time.perf_counter() - t)
        total = sum(totals.values()) / reps
        print(f"\n{stage}: wall {np.median(wall) * 1000:.1f} ms (with readback), passes {total * 1000:.1f} ms")
        for name, v in sorted(totals.items(), key=lambda kv: -kv[1])[:8]:
            print(f"  {name:<18}{v / reps * 1000:7.2f} ms  {100 * v / sum(totals.values()):4.0f} %")


if __name__ == "__main__":
    run(sys.argv[1:] or ["tone", "noise", "local", "definition", "sharpness", "all"])
