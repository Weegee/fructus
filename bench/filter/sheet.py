# SPDX-License-Identifier: GPL-3.0-or-later
"""Example sheets for the user's pick: one photo, every look at strength 100 and the body filter at 50 and 100.

The labels are the working names of the looks (German, as the user picks by them) with their number.
Photos come from outside the repository (public photos with a free licence); nothing is written next to
the code. Images are sRGB codes; the filter runs on the GPU like the app will.
"""

from __future__ import annotations

import time
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

from .body import BodyJob, BodyParams
from .model import FilterGpu, Look, LookJob, rgba8

BACKGROUND = (24, 24, 24)
TEXT = (235, 235, 235)
MUTED = (160, 160, 160)
GAP = 14
COLUMNS = 4
CELL_BOX = (640, 520)   # largest cell, width and height
RENDER_EDGE = 1280      # long edge of the rendered picture before it is shown small
DETAIL_SIZE = (640, 480)
FONT_REGULAR = "/usr/share/fonts/noto/NotoSans-Regular.ttf"
FONT_BOLD = "/usr/share/fonts/noto/NotoSans-Bold.ttf"


def font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont:
    try:
        return ImageFont.truetype(FONT_BOLD if bold else FONT_REGULAR, size)
    except OSError:
        return ImageFont.load_default(size=size)


def load_photo(path: Path, long_edge: int | None) -> np.ndarray:
    """RGB uint8 of a photo, turned upright, scaled down to the long edge if it is longer."""
    img = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
    if long_edge and max(img.size) > long_edge:
        scale = long_edge / max(img.size)
        img = img.resize((round(img.width * scale), round(img.height * scale)), Image.LANCZOS)
    return np.asarray(img)


def fit_cell(img: np.ndarray, box: tuple[int, int]) -> Image.Image:
    pil = Image.fromarray(img)
    scale = min(box[0] / pil.width, box[1] / pil.height)
    return pil.resize((max(1, round(pil.width * scale)), max(1, round(pil.height * scale))), Image.LANCZOS)


def grid(cells: list[tuple[str, np.ndarray]], title: str, subtitle: str, columns: int = COLUMNS,
         box: tuple[int, int] = CELL_BOX) -> Image.Image:
    """Cells with a label under each; all cells share the size of the first one, so the rows line up."""
    shown = [(label, fit_cell(img, box)) for label, img in cells]
    cw, ch = shown[0][1].size
    label_h, head_h = 44, 92
    rows = -(-len(shown) // columns)
    sheet = Image.new("RGB", (GAP + columns * (cw + GAP), head_h + rows * (ch + label_h + GAP)), BACKGROUND)
    draw = ImageDraw.Draw(sheet)
    draw.text((GAP, 14), title, font=font(30, True), fill=TEXT)
    draw.text((GAP, 54), subtitle, font=font(20), fill=MUTED)
    for i, (label, pil) in enumerate(shown):
        x = GAP + (i % columns) * (cw + GAP)
        y = head_h + (i // columns) * (ch + label_h + GAP)
        sheet.paste(pil, (x + (cw - pil.width) // 2, y))
        draw.text((x, y + ch + 8), label, font=font(24, True), fill=TEXT)
    return sheet


def look_cells(gpu: FilterGpu, photo: np.ndarray, looks: list[Look], body: list[float]) -> list[tuple[str, np.ndarray]]:
    rgba = rgba8(photo)
    cells = [("Original", photo)]
    job = LookJob(gpu, rgba)
    try:
        for look in looks:
            cells.append((f"{look.number}  {look.label}", job.render(look, 100.0).rgba[..., :3]))
    finally:
        job.close()
    if body:
        bjob = BodyJob(gpu, rgba)
        try:
            for s in body:
                cells.append((f"Definition {s:g}", bjob.render_body(s).rgba[..., :3]))
        finally:
            bjob.close()
    return cells


def write_look_sheet(gpu: FilterGpu, photo_path: Path, looks: list[Look], out: Path, name: str) -> Path:
    photo = load_photo(photo_path, RENDER_EDGE)
    cells = look_cells(gpu, photo, looks, [50.0, 100.0])
    sheet = grid(cells, f"{name}: alle Looks bei Stärke 100, Definition bei 50 und 100",
                 "Arbeitsnamen. Zum Auswählen: Nummer und Name nennen, zum Beispiel \"5 Warmer Film\".")
    path = out / f"{name}.jpg"
    sheet.save(path, quality=92)
    return path


def write_detail_sheet(gpu: FilterGpu, photo_path: Path, out: Path, name: str, centre: tuple[float, float] = (0.5, 0.45)) -> Path:
    """The body filter at 1:1: crops of the original and of s = 25, 50 and 100 from the full-size render."""
    photo = load_photo(photo_path, 2400)
    h, w = photo.shape[:2]
    cw, ch = min(DETAIL_SIZE[0], w), min(DETAIL_SIZE[1], h)
    x0 = min(max(int(centre[0] * w - cw / 2), 0), w - cw)
    y0 = min(max(int(centre[1] * h - ch / 2), 0), h - ch)
    bjob = BodyJob(gpu, rgba8(photo))
    cells = [("Original", photo[y0:y0 + ch, x0:x0 + cw])]
    try:
        for s in (25.0, 50.0, 100.0):
            cells.append((f"Definition {s:g}", bjob.render_body(s).rgba[y0:y0 + ch, x0:x0 + cw, :3]))
    finally:
        bjob.close()
    sheet = grid(cells, f"{name}: Definition, Ausschnitt 1:1", "Ausschnitt in voller Größe, links das Original.",
                 columns=2, box=(DETAIL_SIZE[0], DETAIL_SIZE[1]))
    path = out / f"{name}-detail.jpg"
    sheet.save(path, quality=92)
    return path


def synthetic_photo(width: int, height: int, seed: int = 3) -> np.ndarray:
    """A colourful test picture without private data: colour fields, a gradient and a little noise."""
    y, x = np.mgrid[0:height, 0:width].astype(np.float32)
    u, v = x / width, y / height
    rng = np.random.default_rng(seed)
    rgb = np.stack([0.25 + 0.6 * u, 0.2 + 0.6 * v, 0.7 - 0.5 * u * v], axis=-1)
    rgb[(u - 0.7) ** 2 + (v - 0.4) ** 2 < 0.02] = (0.85, 0.55, 0.4)
    rgb += rng.normal(0, 0.01, rgb.shape).astype(np.float32)
    return (np.clip(rgb, 0, 1) * 255 + 0.5).astype(np.uint8)


def time_gpu(gpu: FilterGpu, looks: list[Look], width: int = 4000, height: int = 3000, runs: int = 9) -> dict[str, float]:
    """Median GPU time in ms of each look and of the body filter at s = 100 on a picture of width x height."""
    rgba = rgba8(synthetic_photo(width, height))
    job = LookJob(gpu, rgba)
    out: dict[str, float] = {}
    try:
        for look in looks:
            job.render(look, 100.0)
            out[look.id] = float(np.median([job.render(look, 100.0).ms for _ in range(runs)]))
    finally:
        job.close()
    bjob = BodyJob(gpu, rgba)
    try:
        bjob.render_body(100.0)
        out["body"] = float(np.median([bjob.render_body(100.0).ms for _ in range(max(3, runs // 3))]))
        for stages, key in (((1,), "body-denoise"), ((2, 3), "body-local"), ((4,), "body-sharpen"), ((5, 6, 7), "body-finish")):
            p = BodyParams(stages=stages)
            bjob.render_body(100.0, p)
            out[key] = float(np.median([bjob.render_body(100.0, p).ms for _ in range(3)]))
    finally:
        bjob.close()
    return out


__all__ = ["write_look_sheet", "write_detail_sheet", "time_gpu", "grid", "load_photo", "synthetic_photo"]
