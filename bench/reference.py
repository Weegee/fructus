#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes and checks the reference images of the render pipeline (bench/reference/)."""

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
import filtermap
import slidermap

PROG = "reference.py"
REF_DIR = Path(__file__).resolve().parent / "reference"
HELP = f"""usage: {PROG} [check | generate]

Renders the test images with the shaders of core/render on Mesa and compares them with the
reference images in bench/reference/, or writes new references.

Examples:
  Compare the current shaders with the references:
    bench/reference.py check
  Write new references after a deliberate change to the image maths:
    LIBGL_ALWAYS_SOFTWARE=1 bench/reference.py generate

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
    return {"levels": levels, "gradient": gradient, "patches": patches, "detail": detail_image()}


def _noise(shape: tuple[int, ...], seed: int) -> np.ndarray:
    """Integer hash noise in -1..1, the same on every machine and NumPy version (no random generator)."""
    idx = np.indices(shape, dtype=np.uint64)
    h = np.full(shape, seed, np.uint64)
    for axis, mult in zip(idx, (0x9E3779B1, 0x85EBCA6B, 0xC2B2AE35, 0x27D4EB2F)):
        h = (h ^ (axis * np.uint64(mult))) & np.uint64(0xFFFFFFFF)
        h = ((h ^ (h >> np.uint64(15))) * np.uint64(0x2C1B3C6D)) & np.uint64(0xFFFFFFFF)
    h ^= h >> np.uint64(12)
    return (h & np.uint64(0xFFFF)).astype(np.float64) / 32767.5 - 1.0


def detail_image() -> np.ndarray:
    """2048 x 48 RGBA test image for the spatial sliders: sharpness reads its radius from the long edge, so
    the image is long enough for a radius of a pixel or more. Eight sections of 256 px: slanted edges, thin
    lines, coloured noise (sigma about 7 codes), grey noise (about 4), a smooth ramp, colour edges, a checker and a
    disc with alpha."""
    h, w = 48, 2048
    y, x = np.mgrid[0:h, 0:w].astype(np.float64)
    img = np.zeros((h, w, 4), np.float64)
    img[..., 3] = 255
    img[..., :3] = 128
    sx, sy = x % 256, y
    sec = (x // 256).astype(int)
    # 0: a slanted edge of contrast 130 next to a vertical one of contrast 40
    edge = np.where(sx < 100 + (sy - 24) / 3, 60.0, 190.0)
    small = np.where(sx < 190, 100.0, 140.0)
    img[..., :3] = np.where(sec[..., None] == 0, np.where(sx < 150, edge, small)[..., None], img[..., :3])
    # 1: lines one pixel wide, dark on light and light on dark
    lines = np.where(((sx.astype(int) % 24) == 5) | (sy.astype(int) % 16 == 3), 20.0, 215.0)
    lines[:, 128:] = 255 - lines[:, 128:] * 0.9
    img[..., :3] = np.where(sec[..., None] == 1, lines[..., None], img[..., :3])
    # 2: colour noise on a mid colour, 3: grey noise
    rgb = np.stack([_noise((h, w), 1 + c) + _noise((h, w), 11 + c) for c in range(3)], axis=-1) * 8.5
    img[..., :3] = np.where(sec[..., None] == 2, np.array([150, 110, 90]) + rgb, img[..., :3])
    grey = (_noise((h, w), 21) + _noise((h, w), 22)) * 5
    img[..., :3] = np.where(sec[..., None] == 3, 110 + grey[..., None], img[..., :3])
    # 4: a smooth ramp with a tint that changes down the image
    ramp = 20 + 215 * sx / 255
    img[..., :3] = np.where(sec[..., None] == 4, np.stack([ramp, ramp * (0.7 + 0.3 * sy / 47), ramp * (1.0 - 0.3 * sy / 47)], -1), img[..., :3])
    # 5: blocks of saturated colours with hard edges
    blocks = np.array([(230, 30, 30), (30, 200, 60), (40, 60, 220), (240, 220, 40), (30, 200, 210), (220, 40, 200)])
    img[..., :3] = np.where(sec[..., None] == 5, blocks[((sx // 43).astype(int) + (sy // 24).astype(int)) % 6], img[..., :3])
    # 6: a checker of 3 px cells
    img[..., :3] = np.where(sec[..., None] == 6, np.where(((sx // 3).astype(int) + (sy // 3).astype(int)) % 2 == 0, 45.0, 205.0)[..., None], img[..., :3])
    # 7: a disc, light on dark, and alpha that falls to 0 over the last rows
    disc = np.hypot(sx - 128, sy - 24) < 18
    img[..., :3] = np.where(sec[..., None] == 7, np.where(disc, 235.0, 25.0)[..., None], img[..., :3])
    img[..., 3] = np.where(y >= 40, np.round(255 * (47 - y) / 7 * 0.8 + 255 * 0.2 * x / 2047), 255)
    return np.clip(np.rint(img), 0, 255).astype(np.uint8)


def load_cases() -> dict:
    return json.loads((REF_DIR / "cases.json").read_text(encoding="utf-8"))


def case_images(cases: dict, case: dict) -> list[str]:
    """The images a case runs on: its own list, else `defaultImages` of the file."""
    return case.get("images", cases["defaultImages"])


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
        for case in (c for c in cases["cases"] if image in case_images(cases, c)):
            params = fr.Params.from_json(case)
            linear, out = renderer.render(source, params, tile=case.get("tile"))
            tolerance = {**cases["tolerance"], **case.get("tolerance", {})}
            stem = REF_DIR / "expected" / f"{image}--{case['name']}"
            expected = read_png(stem.with_suffix(".png"))
            expected_linear = read_f16(stem.with_suffix(".lin.f16.gz"), (expected.shape[1], expected.shape[0]))
            output_diff = int(np.abs(out.astype(int) - expected.astype(int)).max()) if out.shape == expected.shape else 999
            linear_ulp = 999
            if linear.shape == expected_linear.shape:
                # A value also passes when it is within the absolute tolerance of the case: half-float steps
                # overstate the difference of dark values, and the blur of the sharpness passes adds up many.
                near = np.abs(linear - expected_linear) <= tolerance.get("linearAbs", 0.0)
                linear_ulp = int(np.where(near, 0, fr.f16_ulp_distance(linear, expected_linear)).max())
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
        for case in (c for c in cases["cases"] if name in case_images(cases, c)):
            linear, out = renderer.render(images[name], fr.Params.from_json(case), tile=case.get("tile"))
            stem = REF_DIR / "expected" / f"{name}--{case['name']}"
            write_png(stem.with_suffix(".png"), out)
            write_f16(stem.with_suffix(".lin.f16.gz"), linear)
            written += 2
    (REF_DIR / "mapping-check.json").write_text(json.dumps(slidermap.check_file(), separators=(",", ":")) + "\n", encoding="utf-8")
    (REF_DIR / "filter-check.json").write_text(json.dumps(filtermap.check_file(), separators=(",", ":")) + "\n", encoding="utf-8")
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
