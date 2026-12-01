# SPDX-License-Identifier: GPL-3.0-or-later
"""Blind contact sheets for the visual check: candidates and the phone result under shuffled labels A, B, C, ...

One sheet per slider value shows the whole test image small and 200 % crops at edges, star, ramps, dark
patches and noise patches. Only the synthetic test image and its results are used. The key that says which
label is which goes to a separate file; the sheet itself carries no hint.
"""

from __future__ import annotations

import io
import json
import random
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

from messreihe import auswertung as aw

from . import metrics as mt
from .pipelines import CANDIDATES, NAMES

CROP_W, CROP_H, ZOOM = 160, 120, 2
CELL_W, CELL_H = CROP_W * ZOOM, CROP_H * ZOOM
GAP = 12
HEADER, LABEL_W = 100, 150
WHOLE_W = CELL_W
BACKGROUND = (24, 24, 24)
TEXT = (235, 235, 235)

# (row label, feature name, centre of the crop relative to the feature rectangle: fractions of width and height)
# The sheets are read by the owner, so the row labels and the header are German like the iOS names.
CROPS = (
    ("harte Kante", "hard_edge", (0.5, 0.5)),
    ("schräge Kante", "slanted_edge", (0.5, 0.5)),
    ("Siemensstern", "siemens_star", (0.5, 0.5)),
    ("Verlauf ganz", "ramp_full", (0.30, 0.5)),
    ("dunkler Verlauf", "ramp_dark", (0.05, 0.5)),
    ("dunkle Felder", "dark_region", (0.5, 0.5)),
    ("Rauschen σ 10", "noise_luma10", (0.5, 0.5)),
    ("Farbrauschen", "noise_rgb8", (0.5, 0.5)),
)
WHOLE_LABEL = "ganzes Bild"
FIRST_COLUMN = "Original (uncompressed)"
# iOS name and English name of each slider, as in docs/entwicklung/messreihe.md
SLIDER_NAMES = {"SHA": ("Schatten", "Shadows"), "BRL": ("Brillanz", "Brilliance"),
                "DEF": ("Auflösung", "Definition"), "NRD": ("Störungen reduzieren", "Noise Reduction")}
COUNT_WORDS = {1: "ein", 2: "zwei", 3: "drei", 4: "vier", 5: "fünf"}
FONT_PATHS = ("/usr/share/fonts/TTF/DejaVuSans.ttf", "/usr/share/fonts/dejavu/DejaVuSans.ttf",
              "/usr/share/fonts/noto/NotoSans-Regular.ttf")


def font(size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    """DejaVu Sans if present (it has the glyphs σ and ›), else Pillow's default font."""
    for path in FONT_PATHS:
        if Path(path).is_file():
            return ImageFont.truetype(path, size)
    return ImageFont.load_default(size=size)


def header_lines(slider: str, value: int, n_candidates: int) -> tuple[str, str]:
    """The two header lines of a sheet: which setting was applied and what to judge."""
    de, en = SLIDER_NAMES[slider]
    signed = f"{value:+d}".replace("-", "−")
    if abs(value) == 100:
        position = "Regler ganz nach " + ("rechts" if value > 0 else "links")
    else:
        position = f"Regler auf {signed}"
    first = f"{de} {signed} ({en}, {position}) · Fotos-App: Bearbeiten › Anpassen › {de}"
    last = chr(ord("A") + n_candidates)
    second = (f"Welches Ergebnis sieht am besten aus? Links das Original (unkomprimiert), A bis {last}: "
              f"{COUNT_WORDS.get(n_candidates, n_candidates)} Kandidaten und das iPhone, gemischt.")
    return first, second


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


def phone_path(img: np.ndarray, qtables: dict, icc: bytes | None) -> np.ndarray:
    """Sends 8-bit sRGB codes through the path of the phone result and decodes them as the phone images are.

    sRGB to Display P3, JPEG with 4:2:0 chroma, the quantisation tables of a phone export and its ICC
    profile; then the decode of `metrics.phone_to_srgb`. So a candidate carries the same compression as the
    phone column and the two cannot be told apart by their artefacts.
    """
    lin = aw.SRGB_LUT[img] @ np.linalg.inv(aw.P3_TO_SRGB).T
    buf = io.BytesIO()
    extra = {"icc_profile": icc} if icc else {}
    Image.fromarray(mt.encode_srgb(lin)).save(buf, "JPEG", qtables=qtables, subsampling=2, **extra)
    buf.seek(0)
    return mt.phone_to_srgb(buf)


def build_sheet(columns: list[tuple[str, np.ndarray]], layout: dict, title: str | tuple[str, ...]) -> Image.Image:
    """columns: (header, image) pairs from left to right; title: one line or several."""
    small = font(18)
    big = font(26)
    lines = (title,) if isinstance(title, str) else title
    whole_h = whole(columns[0][1]).height
    height = HEADER + whole_h + GAP + len(CROPS) * (CELL_H + GAP) + GAP
    width = LABEL_W + len(columns) * (CELL_W + GAP)
    sheet = Image.new("RGB", (width, height), BACKGROUND)
    draw = ImageDraw.Draw(sheet)
    for k, line in enumerate(lines):
        draw.text((8, 4 + 28 * k), line, fill=TEXT, font=small)
    for i, (header, img) in enumerate(columns):
        x = LABEL_W + i * (CELL_W + GAP)
        draw.text((x + 6 if i == 0 else x + CELL_W // 2 - 10, 62), header, fill=TEXT, font=big if i else small)
        sheet.paste(whole(img), (x, HEADER))
        for j, (_, feature, centre) in enumerate(CROPS):
            sheet.paste(crop_at(img, layout, feature, centre), (x, HEADER + whole_h + GAP + j * (CELL_H + GAP)))
    draw.text((8, HEADER), WHOLE_LABEL, fill=TEXT, font=small)
    for j, (label, _, _) in enumerate(CROPS):
        draw.text((8, HEADER + whole_h + GAP + j * (CELL_H + GAP) + 4), label, fill=TEXT, font=small)
    return sheet


def write_sheets(data: Path, run: Path, out: Path, key_dir: Path, values: list[tuple[str, int]],
                 seed: int | None) -> int:
    """Writes one sheet per value into `out` and the label key into `key_dir`, never into `out`."""
    if key_dir.resolve() == out.resolve():
        print("lokal_ab.py: error: --key-dir must not be the folder of the sheets", file=sys.stderr)
        return 1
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
    key_dir.mkdir(parents=True, exist_ok=True)
    key: dict[str, dict] = {}
    for n, (slider, value) in enumerate(values):
        rec_id = next((i for i, e in doc["records"].items() if e["slider"] == slider and e["value"] == value), None)
        if rec_id is None:
            print(f"lokal_ab.py: error: no result for {slider} {value:+d} in {results_path}", file=sys.stderr)
            return 1
        src = np.asarray(Image.open(data / "images" / f"{rec_id}_{slider}{value:+d}.jpg").convert("RGB"))
        phone_file = files[rec_id]["file"]
        phone = mt.phone_to_srgb(phone_file)
        with Image.open(phone_file) as export:
            qtables, icc = export.quantization, export.info.get("icc_profile")
        pictures = {c: phone_path(np.asarray(Image.open(run / "render" / f"{rec_id}_{c}.png").convert("RGB")),
                                  qtables, icc) for c in CANDIDATES[slider]}
        pictures["phone"] = phone
        labels = shuffled_labels(list(pictures), seed + n)
        columns = [(FIRST_COLUMN, src)] + [(label, pictures[name]) for label, name in labels.items()]
        name = f"blatt-{slider}{value:+d}.png"
        build_sheet(columns, layout, header_lines(slider, value, len(labels) - 1)).save(out / name)
        key[name] = {"seed": seed + n, "labels": labels}
        print(f"Wrote {out / name}", file=sys.stderr)
    lines = ["Key of the blind sheets. Do not look before you have chosen.", ""]
    for name, k in key.items():
        lines.append(name + ": " + ", ".join(f"{label} = {NAMES.get(c, 'phone result')}" for label, c in k["labels"].items()))
    (key_dir / "schluessel.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    (key_dir / "schluessel.json").write_text(json.dumps(key, indent=1) + "\n", encoding="utf-8")
    print(f"Wrote {len(key)} sheets and {key_dir / 'schluessel.txt'}")
    return 0


# Second round: the colour fix of the local sliders is confirmed on the sliders that lost colour.
OLD_CANDIDATE = {"BRL": "mod", "DEF": "det"}
SLIDER_KEYS = {"SHA": "shadows", "BRL": "brilliance", "DEF": "definition", "NRD": "noise"}


def confirm_header(slider: str, value: int) -> tuple[str, str]:
    """Header of a confirmation sheet: the full setting, then what to judge (three results, shuffled)."""
    first, _ = header_lines(slider, value, 2)
    second = ("Bestätigungsrunde. Welches Ergebnis sieht am besten aus, vor allem bei Farben? Links das Original "
              "(unkomprimiert), A bis C: drei Ergebnisse, gemischt.")
    return first, second


def write_confirmation_sheets(data: Path, old_run: Path, out: Path, key_dir: Path, values: list[tuple[str, int]],
                              seed: int | None) -> int:
    """Per value one sheet with the result of the render chain, the phone result and the old candidate.

    The chain runs on the 12 MP test image like the app (the fructus_render bench renderer, dither on); all
    three results then take the JPEG path of the phone, so the sheet gives no hint which is which. A new
    seed shuffles the labels; the key goes to `key_dir`, never to `out`.
    """
    import fructus_render as fr

    if key_dir.resolve() == out.resolve():
        print("lokal_ab.py: error: --key-dir must not be the folder of the sheets", file=sys.stderr)
        return 1
    results_path = old_run / "results.json"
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
    key_dir.mkdir(parents=True, exist_ok=True)
    renderer = fr.Renderer()
    key: dict[str, dict] = {}
    for n, (slider, value) in enumerate(values):
        rec_id = next((i for i, e in doc["records"].items() if e["slider"] == slider and e["value"] == value), None)
        if rec_id is None or slider not in OLD_CANDIDATE:
            print(f"lokal_ab.py: error: no old result for {slider} {value:+d} in {results_path}", file=sys.stderr)
            return 1
        src = np.asarray(Image.open(data / "images" / f"{rec_id}_{slider}{value:+d}.jpg").convert("RGB"))
        rgba = np.dstack([src, np.full(src.shape[:2], 255, np.uint8)])
        _, chain = renderer.render(rgba, fr.Params(sliders={SLIDER_KEYS[slider]: value}))
        phone_file = files[rec_id]["file"]
        with Image.open(phone_file) as export:
            qtables, icc = export.quantization, export.info.get("icc_profile")
        old = np.asarray(Image.open(old_run / "render" / f"{rec_id}_{OLD_CANDIDATE[slider]}.png").convert("RGB"))
        pictures = {"chain": phone_path(np.ascontiguousarray(chain[..., :3]), qtables, icc),
                    "old": phone_path(old, qtables, icc), "phone": mt.phone_to_srgb(phone_file)}
        labels = shuffled_labels(list(pictures), seed + n)
        columns = [(FIRST_COLUMN, src)] + [(label, pictures[name]) for label, name in labels.items()]
        name = f"blatt2-{slider}{value:+d}.png"
        build_sheet(columns, layout, confirm_header(slider, value)).save(out / name)
        key[name] = {"seed": seed + n, "labels": labels}
        print(f"Wrote {out / name}", file=sys.stderr)
    names = {"chain": "render chain with the colour fix", "old": "old candidate", "phone": "phone result"}
    lines = ["Key of the blind sheets, second round. Do not look before you have chosen.", ""]
    for name, k in key.items():
        lines.append(name + ": " + ", ".join(f"{label} = {names[c]}" for label, c in k["labels"].items()))
    (key_dir / "schluessel.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    (key_dir / "schluessel.json").write_text(json.dumps(key, indent=1) + "\n", encoding="utf-8")
    print(f"Wrote {len(key)} sheets and {key_dir / 'schluessel.txt'}")
    return 0
