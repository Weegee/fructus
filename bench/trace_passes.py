#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Finds the first render pass where the phone and Mesa differ (the trace of TraceDeviceTest against Mesa)."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import numpy as np
from PIL import Image

import fructus_render as fr

PROG = "trace_passes.py"
HELP = f"""usage: {PROG} mesa OUT_DIR | compare PHONE_DIR MESA_DIR [CASE]

Renders the three cases of TraceDeviceTest on Mesa and writes every pass as raw floats, or compares
such a folder with the one the phone wrote (the table marks the first pass above --limit).

Examples:
  LIBGL_ALWAYS_SOFTWARE=1 bench/trace_passes.py mesa ~/Temp/mesa
  bench/trace_passes.py compare ~/Temp/phone/trace ~/Temp/mesa gradient

The phone side is in the comment of core/render/src/androidTest/.../TraceDeviceTest.kt.

Options:
  -h, --help     show this help
  --limit X      mark passes whose largest difference is above X (default 2e-4)
"""

IMAGES = Path(__file__).resolve().parent / "reference" / "input"
# image, case name, sliders, tile: the same as in TraceDeviceTest.kt
CASES = [
    ("gradient", "sbd", {"exposure": 8, "shadows": 60, "brilliance": -50, "definition": 100}, None),
    ("patches", "sbd", {"exposure": 8, "shadows": 60, "brilliance": -50, "definition": 100}, None),
    ("detail", "tiled", {"shadows": 100, "brilliance": 50, "definition": 60, "sharpness": 40}, 300),
]


def write_mesa(out: Path) -> None:
    renderer = fr.Renderer()
    print(f"{PROG}: renderer {renderer.renderer_name}", file=sys.stderr)
    for image, name, sliders, tile in CASES:
        folder = out / f"{image}--{name}"
        folder.mkdir(parents=True, exist_ok=True)
        count = [0]

        def trace(pass_name: str, data: np.ndarray, folder=folder, count=count) -> None:
            h, w = data.shape[:2]
            path = folder / f"{count[0]:03d}_{pass_name.replace(':', '_')}.f32"
            path.write_bytes(np.array([w, h], "<i4").tobytes() + data.astype("<f4").tobytes())
            count[0] += 1

        renderer.trace = trace
        source = np.array(Image.open(IMAGES / f"{image}.png").convert("RGBA"))
        renderer.render(source, fr.Params(sliders=sliders), tile=tile)
        print(f"{folder}  {count[0]} passes")


def load(path: Path) -> np.ndarray:
    raw = path.read_bytes()
    w, h = np.frombuffer(raw[:8], "<i4")
    return np.frombuffer(raw[8:], "<f4").reshape(h, w, 4)


def compare(phone: Path, mesa: Path, only: str | None, limit: float) -> None:
    for case in sorted(p.name for p in phone.iterdir()):
        if only and only not in case:
            continue
        print(case)
        marked = False
        for f in sorted((phone / case).iterdir()):
            diff = np.abs(load(f) - load(mesa / case / f.name))
            first = not marked and diff.max() > limit
            marked = marked or first
            print(f"{'>' if first else ' '} {f.stem:36s} max {diff.max():.2e}  mean {diff.mean():.2e}")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(prog=PROG, add_help=False)
    parser.add_argument("-h", "--help", action="store_true")
    parser.add_argument("--limit", type=float, default=2e-4)
    parser.add_argument("args", nargs="*")
    ns = parser.parse_args(argv)
    if ns.help:
        print(HELP, end="")
        return 0
    a = ns.args
    if len(a) == 2 and a[0] == "mesa":
        write_mesa(Path(a[1]))
    elif len(a) in (3, 4) and a[0] == "compare":
        compare(Path(a[1]), Path(a[2]), a[3] if len(a) == 4 else None, ns.limit)
    else:
        print(HELP, end="", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
