#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes and checks the reference images of the render pipeline (bench/referenz/)."""

from __future__ import annotations

import argparse
import gzip
import json
import os
import sys
from pathlib import Path

import numpy as np
from PIL import Image

import fructus_render as fr
import slidermap

PROG = "referenz.py"
REF_DIR = Path(__file__).resolve().parent / "referenz"
HELP = f"""usage: {PROG} [check | generate]

Renders the test images with the shaders of core/render on Mesa and compares them with the
reference images in bench/referenz/, or writes new references.

Examples:
  Compare the current shaders with the references:
    bench/referenz.py check
  Write new references after a deliberate change to the image maths:
    LIBGL_ALWAYS_SOFTWARE=1 bench/referenz.py generate

Options:
  -h, --help   show this help
"""


def test_images() -> dict[str, np.ndarray]:
    """Synthetic RGBA test images; no photos, so the repository stays free of personal data."""
    levels = np.full((64, 64, 4), 255, np.uint8)
    cells = np.arange(256, dtype=np.uint8).reshape(16, 16).repeat(2, 0).repeat(2, 1)
    for qy, qx, channels in ((0, 0, (0, 1, 2)), (0, 1, (0,)), (1, 0, (1,)), (1, 1, (2,))):
        block = np.zeros((32, 32, 3), np.uint8)
        for c in channels:
            block[..., c] = cells
        levels[qy * 32:qy * 32 + 32, qx * 32:qx * 32 + 32, :3] = block

    y, x = np.mgrid[0:64, 0:96].astype(np.float64)
    gradient = np.zeros((64, 96, 4), np.float64)
    gradient[..., 0] = x / 95
    gradient[..., 1] = y / 63
    gradient[..., 2] = 1 - x / 95 * 0.7
    gradient[..., 3] = 1.0
    gradient[40:56, 8:40, :3] = np.where((x[40:56, 8:40] // 4 + y[40:56, 8:40] // 4) % 2 == 0, 1.0, 0.0)[..., None]
    gradient[56:, :, 3] = x[56:] / 95
    gradient = np.round(gradient * 255).astype(np.uint8)

    colours = [(255, 0, 0), (0, 255, 0), (0, 0, 255), (255, 255, 0), (0, 255, 255), (255, 0, 255),
               (230, 180, 150), (90, 140, 60), (120, 170, 230), (250, 250, 250), (5, 5, 5), (128, 128, 128)]
    patches = np.full((48, 64, 4), 255, np.uint8)
    for i, colour in enumerate(colours):
        row, col = divmod(i, 4)
        patches[row * 16:row * 16 + 16, col * 16:col * 16 + 16, :3] = colour
    return {"levels": levels, "gradient": gradient, "patches": patches}


def load_cases() -> dict:
    return json.loads((REF_DIR / "cases.json").read_text(encoding="utf-8"))


def read_png(path: Path) -> np.ndarray:
    with Image.open(path) as image:
        return np.asarray(image.convert("RGBA"), np.uint8).copy()


def write_png(path: Path, pixels: np.ndarray) -> None:
    Image.fromarray(pixels, "RGBA").save(path, optimize=True)


def read_f16(path: Path, shape: tuple[int, int]) -> np.ndarray:
    data = gzip.decompress(path.read_bytes())
    return np.frombuffer(data, "<f2").reshape(shape[1], shape[0], 4).astype(np.float32)


def write_f16(path: Path, pixels: np.ndarray) -> None:
    path.write_bytes(gzip.compress(pixels.astype("<f2").tobytes(), compresslevel=9, mtime=0))


def compare(renderer: fr.Renderer) -> list[dict]:
    """One result per image and case: largest deviation of the 8-bit and of the linear image."""
    cases = load_cases()
    results = []
    for image in cases["images"]:
        source = read_png(REF_DIR / "input" / f"{image}.png")
        for case in cases["cases"]:
            params = fr.Params.from_json(case)
            linear, out = renderer.render(source, params)
            tolerance = {**cases["tolerance"], **case.get("tolerance", {})}
            stem = REF_DIR / "expected" / f"{image}--{case['name']}"
            expected = read_png(stem.with_suffix(".png"))
            expected_linear = read_f16(stem.with_suffix(".lin.f16.gz"), (expected.shape[1], expected.shape[0]))
            output_diff = int(np.abs(out.astype(int) - expected.astype(int)).max()) if out.shape == expected.shape else 999
            linear_ulp = int(fr.f16_ulp_distance(linear, expected_linear).max()) if linear.shape == expected_linear.shape else 999
            results.append({
                "image": image, "case": case["name"], "output8": output_diff, "linearF16Ulp": linear_ulp,
                "ok": output_diff <= tolerance["output8"] and linear_ulp <= tolerance["linearF16Ulp"],
            })
    return results


def generate(renderer: fr.Renderer) -> int:
    cases = load_cases()
    (REF_DIR / "input").mkdir(exist_ok=True)
    (REF_DIR / "expected").mkdir(exist_ok=True)
    images = test_images()
    written = 0
    for name in cases["images"]:
        write_png(REF_DIR / "input" / f"{name}.png", images[name])
        written += 1
        for case in cases["cases"]:
            linear, out = renderer.render(images[name], fr.Params.from_json(case))
            stem = REF_DIR / "expected" / f"{name}--{case['name']}"
            write_png(stem.with_suffix(".png"), out)
            write_f16(stem.with_suffix(".lin.f16.gz"), linear)
            written += 2
    (REF_DIR / "mapping-check.json").write_text(json.dumps(slidermap.check_file(), separators=(",", ":")) + "\n", encoding="utf-8")
    written += 1
    print(f"Wrote {written} files to {REF_DIR.relative_to(Path.cwd()) if REF_DIR.is_relative_to(Path.cwd()) else REF_DIR}")
    print(f"Renderer: {renderer.renderer_name}")
    return 0


def paint(text: str, code: str) -> str:
    if sys.stdout.isatty() and "NO_COLOR" not in os.environ and os.environ.get("TERM") != "dumb":
        return f"\033[{code}m{text}\033[0m"
    return text


def check(renderer: fr.Renderer) -> int:
    results = compare(renderer)
    failed = [r for r in results if not r["ok"]]
    if failed:
        print(paint(f"✗ {len(failed)} of {len(results)} renders differ from the references", "1;31"))
    else:
        print(paint(f"✓ All {len(results)} renders match the references", "1;32"))
    print(paint(f"  Renderer: {renderer.renderer_name}", "2"))
    for r in results:
        mark = paint("✓", "32") if r["ok"] else paint("✗", "31")
        print(f"{mark} {r['image']:<9} {r['case']:<20} 8 bit: {r['output8']} step  linear: {r['linearF16Ulp']} f16 step")
    return 1 if failed else 0


def main(argv: list[str]) -> int:
    if argv and argv[0] in ("-h", "--help"):
        print(HELP, end="")
        return 0
    if len(argv) != 1 or argv[0] not in ("check", "generate"):
        print(HELP, end="", file=sys.stderr)
        return 2
    try:
        renderer = fr.Renderer()
    except fr.RenderError as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1
    return generate(renderer) if argv[0] == "generate" else check(renderer)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
