# SPDX-License-Identifier: GPL-3.0-or-later
"""Blind contact sheets for the visual check: candidates and the phone result under shuffled labels A, B, C, ...

One sheet per slider value shows the whole test image small and 200 % crops at edges, star, ramps, dark
patches and noise patches. Only the synthetic test image and its results are used. The key that says which
label is which goes to a separate file; the sheet itself carries no hint.
"""

from __future__ import annotations

import json
import random
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

from . import metrics as mt
from .pipelines import CANDIDATES, NAMES

CROP_W, CROP_H, ZOOM = 160, 120, 2
CELL_W, CELL_H = CROP_W * ZOOM, CROP_H * ZOOM
GAP = 12
HEADER, LABEL_W = 62, 150
WHOLE_W = CELL_W
BACKGROUND = (24, 24, 24)
TEXT = (235, 235, 235)

# (row label, feature name, centre of the crop relative to the feature rectangle: fractions of width and height)
CROPS = (
    ("hard edge", "hard_edge", (0.5, 0.5)),
    ("slanted edge", "slanted_edge", (0.5, 0.5)),
    ("star", "siemens_star", (0.5, 0.5)),
    ("full ramp", "ramp_full", (0.30, 0.5)),
    ("dark ramp", "ramp_dark", (0.05, 0.5)),
    ("dark patches", "dark_region", (0.5, 0.5)),
    ("noise, sigma 10", "noise_luma10", (0.5, 0.5)),
    ("noise, colour", "noise_rgb8", (0.5, 0.5)),
)


def shuffled_labels(names: list[str], seed: int) -> dict[str, str]:
    """Maps the names to the labels A, B, C, ... in a shuffled order; the same seed gives the same order."""
    order = list(names)
    random.Random(seed).shuffle(order)
    return {chr(ord("A") + i): name for i, name in enumerate(order)}


def crop_at(img: np.ndarray, layout: dict, feature: str, centre: tuple[float, float]) -> Image.Image:
    x, y, w, h = mt.rect(layout, feature)
    cx, cy = int(x + centre[0] * w), int(y + centre[1] * h)
    x0 = min(max(cx - CROP_W // 2, 0), img.shape[1] - CROP_W)
    y0 = min(max(cy - CROP_H // 2, 0), img.shape[0] - CROP_H)
    tile = Image.fromarray(np.ascontiguousarray(img[y0:y0 + CROP_H, x0:x0 + CROP_W]))
    return tile.resize((CELL_W, CELL_H), Image.NEAREST)


def whole(img: np.ndarray) -> Image.Image:
    h, w = img.shape[:2]
    return Image.fromarray(np.ascontiguousarray(img)).resize((WHOLE_W, round(WHOLE_W * h / w)), Image.LANCZOS)


def build_sheet(columns: list[tuple[str, np.ndarray]], layout: dict, title: str) -> Image.Image:
    """columns: (header, image) pairs from left to right."""
    font = ImageFont.load_default(size=18)
    big = ImageFont.load_default(size=26)
    whole_h = whole(columns[0][1]).height
    height = HEADER + whole_h + GAP + len(CROPS) * (CELL_H + GAP) + GAP
    width = LABEL_W + len(columns) * (CELL_W + GAP)
    sheet = Image.new("RGB", (width, height), BACKGROUND)
    draw = ImageDraw.Draw(sheet)
    draw.text((8, 4), title, fill=TEXT, font=font)
    for i, (header, img) in enumerate(columns):
        x = LABEL_W + i * (CELL_W + GAP)
        draw.text((x + CELL_W // 2 - 10, 28), header, fill=TEXT, font=big)
        sheet.paste(whole(img), (x, HEADER))
        for j, (_, feature, centre) in enumerate(CROPS):
            sheet.paste(crop_at(img, layout, feature, centre), (x, HEADER + whole_h + GAP + j * (CELL_H + GAP)))
    draw.text((8, HEADER), "whole image", fill=TEXT, font=font)
    for j, (label, _, _) in enumerate(CROPS):
        draw.text((8, HEADER + whole_h + GAP + j * (CELL_H + GAP) + 4), label, fill=TEXT, font=font)
    return sheet


def write_sheets(data: Path, run: Path, out: Path, values: list[tuple[str, int]], seed: int | None) -> int:
    results_path = run / "results.json"
    measured = data / "auswertung" / "messwerte" / "messwerte.json"
    for path in (results_path, measured, data / "manifest.json"):
        if not path.is_file():
            print(f"lokal_ab.py: error: {path} not found", file=sys.stderr)
            return 1
    doc = json.loads(results_path.read_text(encoding="utf-8"))
    files = json.loads(measured.read_text(encoding="utf-8"))["images"]
    layout = json.loads((data / "manifest.json").read_text(encoding="utf-8"))["layouts"]["master"]
    seed = random.SystemRandom().randrange(1, 10**6) if seed is None else seed
    out.mkdir(parents=True, exist_ok=True)
    key: dict[str, dict] = {}
    for n, (slider, value) in enumerate(values):
        rec_id = next((i for i, e in doc["records"].items() if e["slider"] == slider and e["value"] == value), None)
        if rec_id is None:
            print(f"lokal_ab.py: error: no result for {slider} {value:+d} in {results_path}", file=sys.stderr)
            return 1
        src = np.asarray(Image.open(data / "images" / f"{rec_id}_{slider}{value:+d}.jpg").convert("RGB"))
        phone = mt.phone_to_srgb(files[rec_id]["file"])
        pictures = {c: np.asarray(Image.open(run / "render" / f"{rec_id}_{c}.png").convert("RGB"))
                    for c in CANDIDATES[slider]}
        pictures["phone"] = phone
        labels = shuffled_labels(list(pictures), seed + n)
        columns = [("Original", src)] + [(label, pictures[name]) for label, name in labels.items()]
        name = f"blatt-{slider}{value:+d}.png"
        build_sheet(columns, layout, f"Check {slider} {value:+d}: which result looks best? Original on the left.").save(out / name)
        key[name] = {"seed": seed + n, "labels": labels}
        print(f"Wrote {out / name}", file=sys.stderr)
    lines = ["Key of the blind sheets. Do not look before you have chosen.", ""]
    for name, k in key.items():
        lines.append(name + ": " + ", ".join(f"{label} = {NAMES.get(c, 'phone result')}" for label, c in k["labels"].items()))
    (out / "schluessel.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    (out / "schluessel.json").write_text(json.dumps(key, indent=1) + "\n", encoding="utf-8")
    print(f"Wrote {len(key)} sheets and {out / 'schluessel.txt'}")
    return 0
