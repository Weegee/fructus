# SPDX-License-Identifier: GPL-3.0-or-later
"""Example sheets for the user's pick: one photo, every look at strength 100 and the gym filter at 50 and 100.

The labels are the working names of the looks (German, as the user picks by them) with their number.
Photos come from outside the repository (public photos with a free licence); nothing is written next to
the code. Images are sRGB codes; the filter runs on the GPU like the app will.
"""

from __future__ import annotations

import json
import time
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageOps

from .gym import GymJob, GymParams
from .model import FilterGpu, Look, LookJob, oklab, rgba8, srgb_to_linear

BACKGROUND = (24, 24, 24)
TEXT = (235, 235, 235)
MUTED = (160, 160, 160)
GAP = 14
COLUMNS = 4
CELL_BOX = (640, 520)   # largest cell, width and height
RENDER_EDGE = 1280      # long edge of the rendered picture before it is shown small
GYM_EDGE = 1600         # long edge of the Gym sheets
GYM_BOX = (440, 560)    # largest cell of the Gym sheets
DETAIL_EDGE = 2400      # the detail crops come from a render of this long edge
DETAIL_CROP = (320, 240)  # crop size in source pixels, shown at 200 %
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


def look_cells(gpu: FilterGpu, photo: np.ndarray, looks: list[Look], gym: list[float]) -> list[tuple[str, np.ndarray]]:
    rgba = rgba8(photo)
    cells = [("Original", photo)]
    job = LookJob(gpu, rgba)
    try:
        for look in looks:
            cells.append((f"{look.number}  {look.label}", job.render(look, 100.0).rgba[..., :3]))
    finally:
        job.close()
    if gym:
        bjob = GymJob(gpu, rgba)
        try:
            for s in gym:
                cells.append((f"Gym {s:g}", bjob.render_gym(s).rgba[..., :3]))
        finally:
            bjob.close()
    return cells


def write_look_sheet(gpu: FilterGpu, photo_path: Path, looks: list[Look], out: Path, name: str) -> Path:
    photo = load_photo(photo_path, RENDER_EDGE)
    cells = look_cells(gpu, photo, looks, [50.0, 100.0])
    sheet = grid(cells, f"{name}: alle Looks bei Stärke 100, Gym bei 50 und 100",
                 "Arbeitsnamen. Zum Auswählen: Nummer und Name nennen, zum Beispiel \"5 Warmer Film\".")
    path = out / f"looks-{name}.jpg"
    sheet.save(path, quality=92)
    return path


def gym_name(stem: str) -> str:
    """File stem of the Gym sheets of a photo: gym-1 stays gym-1, portrait-dark becomes gym-portrait-dark."""
    return stem if stem.startswith("gym-") else f"gym-{stem}"


def write_gym_sheet(gpu: FilterGpu, photo_path: Path, out: Path, name: str, levels: tuple = (25.0, 50.0, 75.0, 100.0),
                    params: GymParams | None = None) -> Path:
    """The photo next to the Gym filter at 25, 50, 75 and 100, whole picture."""
    photo = load_photo(photo_path, GYM_EDGE)
    job = GymJob(gpu, rgba8(photo))
    cells = [("Original", photo)]
    try:
        for s in levels:
            cells.append((f"Gym {s:g}", job.render_gym(s, params).rgba[..., :3]))
    finally:
        job.close()
    sheet = grid(cells, f"{name}: Gym bei {', '.join(f'{s:g}' for s in levels)}", "Links das Original.",
                 columns=len(cells), box=GYM_BOX)
    path = out / f"{gym_name(name)}.jpg"
    sheet.save(path, quality=92)
    return path


def auto_crops(photo: np.ndarray) -> list[tuple[str, float, float]]:
    """Crop centres when no crops file names them: the most skin-coloured block, the block with the most
    skin edge, and the block with the least skin that still has detail. Blocks of an 8 x 8 grid."""
    lin = srgb_to_linear(photo / 255.0)
    lab = oklab(lin)
    chroma = np.hypot(lab[..., 1], lab[..., 2])
    hue = np.degrees(np.arctan2(lab[..., 2], lab[..., 1]))
    skin = ((np.abs((hue - 52 + 180) % 360 - 180) < 20) & (chroma > 0.03) & (chroma < 0.18)
            & (lab[..., 0] > 0.25) & (lab[..., 0] < 0.92)).astype(np.float32)
    luma = lab[..., 0]
    h, w = skin.shape
    gy, gx = 8, 8
    best: dict[str, tuple[float, int, int]] = {}
    for j in range(gy):
        for i in range(gx):
            sl = (slice(j * h // gy, (j + 1) * h // gy), slice(i * w // gx, (i + 1) * w // gx))
            frac = float(skin[sl].mean())
            detail = float(np.abs(np.diff(luma[sl], axis=1)).mean())
            for key, score in (("Haut", frac), ("Kante", frac * (1 - frac) * detail),
                               ("Hintergrund", (1 - frac) * detail)):
                if key not in best or score > best[key][0]:
                    best[key] = (score, i, j)
    return [(key, (i + 0.5) / gx, (j + 0.5) / gy) for key, (_, i, j) in best.items()]


def read_crops(folder: Path, stem: str, photo: np.ndarray) -> list[tuple[str, float, float]]:
    """Crops of a photo from `crops.json` in the photo folder ({"stem": [[label, x, y], ...]}, x and y as fractions
    of the width and height) or the automatic ones."""
    path = folder / "crops.json"
    if path.is_file():
        table = json.loads(path.read_text(encoding="utf-8"))
        if stem in table:
            return [(str(label), float(x), float(y)) for label, x, y in table[stem]]
    return auto_crops(photo)


def write_detail_sheet(gpu: FilterGpu, photo_path: Path, out: Path, name: str, params: GymParams | None = None) -> Path:
    """Gym at 200 %: per crop (arm and shoulder, face, skin, background ...) the original and Gym 50 and 100,
    each source pixel shown as 2 x 2, from the render at 2400 px."""
    photo = load_photo(photo_path, DETAIL_EDGE)
    h, w = photo.shape[:2]
    cw, ch = min(DETAIL_CROP[0], w), min(DETAIL_CROP[1], h)
    job = GymJob(gpu, rgba8(photo))
    try:
        renders = {s: job.render_gym(s, params).rgba[..., :3] for s in (50.0, 100.0)}
    finally:
        job.close()
    cells = []
    for label, cx, cy in read_crops(photo_path.parent, photo_path.stem, photo):
        x0 = min(max(int(cx * w - cw / 2), 0), w - cw)
        y0 = min(max(int(cy * h - ch / 2), 0), h - ch)
        for title, img in (("Original", photo), ("Gym 50", renders[50.0]), ("Gym 100", renders[100.0])):
            crop = img[y0:y0 + ch, x0:x0 + cw]
            cells.append((f"{label}: {title}", np.asarray(Image.fromarray(crop).resize((cw * 2, ch * 2), Image.NEAREST))))
    sheet = grid(cells, f"{name}: Gym, Ausschnitte bei 200 %", "Je Ausschnitt links das Original, dann Gym 50 und Gym 100.",
                 columns=3, box=(cw * 2, ch * 2))
    path = out / f"{gym_name(name)}-detail.jpg"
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
    """Median GPU time in ms of each look and of the gym filter at s = 100 on a picture of width x height."""
    rgba = rgba8(synthetic_photo(width, height))
    job = LookJob(gpu, rgba)
    out: dict[str, float] = {}
    try:
        for look in looks:
            job.render(look, 100.0)
            out[look.id] = float(np.median([job.render(look, 100.0).ms for _ in range(runs)]))
    finally:
        job.close()
    bjob = GymJob(gpu, rgba)
    try:
        bjob.render_gym(100.0)
        out["gym"] = float(np.median([bjob.render_gym(100.0).ms for _ in range(max(3, runs // 3))]))
        for stages, key in (((1,), "gym-denoise"), ((2, 3), "gym-local"), ((4,), "gym-sharpen"), ((5, 6, 7), "gym-finish")):
            p = GymParams(stages=stages)
            bjob.render_gym(100.0, p)
            out[key] = float(np.median([bjob.render_gym(100.0, p).ms for _ in range(3)]))
    finally:
        bjob.close()
    return out


__all__ = ["write_look_sheet", "write_gym_sheet", "write_detail_sheet", "gym_name", "auto_crops", "read_crops", "time_gpu", "grid", "load_photo", "synthetic_photo"]
