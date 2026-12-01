#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Writes the synthetic test images for the slider measurement series (milestone M3).

The owner edits the images in the Photos app of an iPhone by hand; the results come back and
are compared with Fructus. Everything here is synthetic: no photos, so nothing personal is
in the repository. See docs/development/measurements.md for the procedure.

The script is one file on purpose: it runs as `python3 -I`, which cannot import siblings.
"""

from __future__ import annotations

import hashlib
import json
import struct
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

PROG = "testimages.py"
VERSION = 1
W, H = 4032, 3024  # 12 MP, the size of an iPhone main camera photo
BG = 118  # sRGB code value of 18 % linear grey, the contrast pivot of the render chain
HALD_LEVEL = 8  # 64 nodes per channel, 512 x 512 pixels
HALD12_LEVEL = 12  # 144 nodes per channel, 1728 x 1728 pixels
CODE_BITS = 16
CODE_PREFIX = (1, 0)  # start marker in front of the index bits

HELP = f"""Usage: {PROG} OUTDIR [--format jpeg|png|both] [--only BLOCKS] [--base-only]
       {PROG} --list

Writes the synthetic test images and manifest.json of the measurement series to OUTDIR.
Each image carries its ID as text and as a block code in the top strip.

Examples:
  Write everything (80 JPEGs):
    python3 -I bench/measurements/testimages.py ~/Bilder/fructus-measurements/images
  Only the sliders and the order check, as PNG:
    python3 -I bench/measurements/testimages.py OUT --only A,B --format png
  Print the edit list without writing files:
    python3 -I bench/measurements/testimages.py --list

Options:
  --format F    series image format: jpeg (default, quality 100, 4:4:4), png or both
  --only LIST   blocks to write, comma separated: A sliders, B order, C colour space, D filters
  --base-only   write only the unlabelled base images in base/
  --list        print the edit list and exit
  -h, --help    show this help

Exit status: 0 done, 1 error, 2 usage error.
Docs: docs/development/measurements.md
"""

# --- Edit plan ---------------------------------------------------------------------------------

# code, English name, German name on the iPhone, values
SLIDERS = [
    ("EXP", "Exposure", "Belichtung", (-100, -50, 50, 100)),
    ("BRL", "Brilliance", "Brillanz", (-100, -50, 50, 100)),
    ("HIG", "Highlights", "Glanzlichter", (-100, -50, 50, 100)),
    ("SHA", "Shadows", "Schatten", (-100, -50, 50, 100)),
    ("CON", "Contrast", "Kontrast", (-100, -50, 50, 100)),
    ("BRT", "Brightness", "Helligkeit", (-100, -50, 50, 100)),
    ("BLK", "Black Point", "Schwarzpunkt", (-100, -50, 50, 100)),
    ("SAT", "Saturation", "Sättigung", (-100, -50, 50, 100)),
    ("VIB", "Vibrance", "Lebendigkeit", (-100, -50, 50, 100)),
    ("WRM", "Warmth", "Wärme", (-100, -50, 50, 100)),
    ("TNT", "Tint", "Farbton", (-100, -50, 50, 100)),
    ("SHP", "Sharpness", "Schärfe", (25, 50, 75, 100)),
    ("DEF", "Definition", "Auflösung", (25, 50, 75, 100)),
    ("NRD", "Noise Reduction", "Störungen reduzieren", (25, 50, 75, 100)),
    ("VIG", "Vignette", "Vignette", (-100, -50, 50, 100)),
]
SLIDER = {s[0]: s for s in SLIDERS}

# Two sliders on one image; the first pair and its reverse test whether the set order matters.
ORDER_PAIRS = [
    (("EXP", 50), ("CON", 50)),
    (("CON", 50), ("EXP", 50)),
    (("EXP", 50), ("BLK", 50)),
    (("BRT", 50), ("CON", 50)),
    (("CON", 50), ("SAT", 50)),
    (("WRM", 50), ("SAT", 50)),
    (("SAT", 50), ("VIB", 50)),
    (("EXP", 50), ("WRM", 50)),
]
# The same sliders on the Display P3 copy of the master image.
COLOUR_SPACE = [("SAT", 50), ("EXP", 50), ("CON", 50)]
# code, English name, German name on the iPhone (observed in the screen recording)
FILTERS = [
    ("VIV", "Vivid", "Strahlend"),
    ("VVW", "Vivid Warm", "Strahlend warm"),
    ("VVC", "Vivid Cool", "Strahlend kalt"),
    ("DRA", "Dramatic", "Dramatisch"),
    ("DRW", "Dramatic Warm", "Dramatisch warm"),
    ("DRC", "Dramatic Cool", "Dramatisch kalt"),
    ("MON", "Mono", "S/W Mittel"),
    ("SIL", "Silvertone", "Silbertöne"),
    ("NOI", "Noir", "S/W Dunkel"),
]


def fmt_value(value: int) -> str:
    return f"{value:+d}"


def plan() -> list[dict]:
    """All series images in order; `index` is the number in the block code."""
    cells: list[dict] = []

    def add(block: str, label: str, layout: str, profile: str, edits: list[dict], stem: str):
        n = sum(1 for c in cells if c["block"] == block) + 1
        cell_id = f"{block}{n:02d}"
        cells.append({
            "index": len(cells) + 1,
            "id": cell_id,
            "block": block,
            "file": f"{cell_id}_{stem}",
            "label": f"{cell_id}  {label}",
            "layout": layout,
            "profile": profile,
            "edits": edits,
        })

    def slider_edit(code: str, value: int) -> dict:
        _, en, de, _ = SLIDER[code]
        return {"kind": "slider", "code": code, "name": en, "name_de": de, "value": value}

    def tag(code: str, value: int) -> str:
        return f"{code}{fmt_value(value)}"

    for code, _, _, values in SLIDERS:
        for v in values:
            add("A", f"{code} {fmt_value(v)}", "master", "sRGB", [slider_edit(code, v)],
                tag(code, v))
    for first, second in ORDER_PAIRS:
        add("B", f"{first[0]} {fmt_value(first[1])}  {second[0]} {fmt_value(second[1])}",
            "master", "sRGB", [slider_edit(*first), slider_edit(*second)],
            f"{tag(*first)}_{tag(*second)}")
    for code, v in COLOUR_SPACE:
        add("C", f"{code} {fmt_value(v)}  P3", "master", "Display P3", [slider_edit(code, v)],
            f"{tag(code, v)}_P3")
    for code, en, de in FILTERS:
        add("D", f"FLT {code}", "hald12", "sRGB",
            [{"kind": "filter", "code": code, "name": en, "name_de": de}], f"FLT-{code}")
    return cells


# --- Colour profiles -----------------------------------------------------------------------------

D50 = (0.9642, 1.0, 0.8249)
D65_XY = (0.3127, 0.3290)
PRIMARIES = {
    "sRGB": ((0.640, 0.330), (0.300, 0.600), (0.150, 0.060)),
    "Display P3": ((0.680, 0.320), (0.265, 0.690), (0.150, 0.060)),
}
BRADFORD = np.array([[0.8951, 0.2664, -0.1614], [-0.7502, 1.7135, 0.0367],
                     [0.0389, -0.0685, 1.0296]])


def _xyz(x: float, y: float) -> np.ndarray:
    return np.array([x / y, 1.0, (1 - x - y) / y])


def _colorants(name: str) -> np.ndarray:
    """Columns are the red, green and blue colorants adapted to D50 (ICC PCS)."""
    prim = np.array([_xyz(*p) for p in PRIMARIES[name]]).T
    white = _xyz(*D65_XY)
    scale = np.linalg.solve(prim, white)
    to_xyz = prim * scale
    src, dst = BRADFORD @ white, BRADFORD @ np.array(D50)
    adapt = np.linalg.inv(BRADFORD) @ np.diag(dst / src) @ BRADFORD
    return adapt @ to_xyz


def _s15(value: float) -> bytes:
    return struct.pack(">i", int(round(value * 65536)))


def icc_profile(name: str) -> bytes:
    """A small ICC v2 matrix/TRC profile with the sRGB curve, for `sRGB` or `Display P3`."""
    cols = _colorants(name)
    t = np.linspace(0.0, 1.0, 1024)
    curve = np.where(t <= 0.04045, t / 12.92, ((t + 0.055) / 1.055) ** 2.4)
    trc = b"curv" + bytes(4) + struct.pack(">I", 1024) + \
        np.rint(curve * 65535).astype(">u2").tobytes()

    def xyz_tag(vec) -> bytes:
        return b"XYZ " + bytes(4) + b"".join(_s15(float(v)) for v in vec)

    def text(s: str) -> bytes:
        return b"text" + bytes(4) + s.encode("ascii") + b"\0"

    desc = name.encode("ascii") + b"\0"
    desc_tag = b"desc" + bytes(4) + struct.pack(">I", len(desc)) + desc + bytes(4 + 4 + 2 + 1 + 67)
    tags = [
        (b"desc", desc_tag), (b"cprt", text("GPL-3.0-or-later, generated by testimages.py")),
        (b"wtpt", xyz_tag(D50)),
        (b"rXYZ", xyz_tag(cols[:, 0])), (b"gXYZ", xyz_tag(cols[:, 1])),
        (b"bXYZ", xyz_tag(cols[:, 2])),
        (b"rTRC", trc), (b"gTRC", trc), (b"bTRC", trc),
    ]
    offset = 128 + 4 + 12 * len(tags)
    table, body = b"", b""
    for sig, data in tags:
        pad = (-len(data)) % 4
        table += sig + struct.pack(">II", offset + len(body), len(data))
        body += data + bytes(pad)
    size = offset + len(body)
    header = struct.pack(">I4sI4s4s4s", size, b"\0\0\0\0", 0x02400000, b"mntr", b"RGB ", b"XYZ ")
    header += bytes(12) + b"acsp" + bytes(4 + 4 + 4 + 4 + 8 + 4)
    header += b"".join(_s15(v) for v in D50) + bytes(4 + 16 + 28)
    return header + struct.pack(">I", len(tags)) + table + body


# --- HaldCLUT ------------------------------------------------------------------------------------

def hald_identity(level: int) -> np.ndarray:
    """The identity HaldCLUT: red runs fastest, then green, then blue; side = level cubed."""
    n = level * level
    side = level ** 3
    i = np.arange(side * side)
    nodes = np.stack([i % n, (i // n) % n, i // (n * n)], axis=1).astype(np.float64)
    return np.rint(nodes * 255.0 / (n - 1)).astype(np.uint8).reshape(side, side, 3)


def hald_apply(img: np.ndarray, hald: np.ndarray, level: int) -> np.ndarray:
    """Applies a HaldCLUT to an 8-bit image by trilinear interpolation."""
    n = level * level
    lut = hald.reshape(n, n, n, 3).astype(np.float64)  # indexed [b, g, r]
    pos = img.astype(np.float64) * (n - 1) / 255.0
    lo = np.minimum(np.floor(pos).astype(np.intp), n - 2)
    frac = pos - lo
    out = np.zeros(img.shape, np.float64)
    for db in (0, 1):
        for dg in (0, 1):
            for dr in (0, 1):
                wgt = (np.where(dr, frac[..., 0], 1 - frac[..., 0])
                       * np.where(dg, frac[..., 1], 1 - frac[..., 1])
                       * np.where(db, frac[..., 2], 1 - frac[..., 2]))
                node = lut[lo[..., 2] + db, lo[..., 1] + dg, lo[..., 0] + dr]
                out += wgt[..., None] * node
    return np.clip(np.rint(out), 0, 255).astype(np.uint8)


# --- Layouts -------------------------------------------------------------------------------------

# 24 patches in the order of the common colour checker; sRGB code values, documented here only.
CHART = [
    ("dark skin", (115, 82, 68)), ("light skin", (194, 150, 130)), ("blue sky", (98, 122, 157)),
    ("foliage", (87, 108, 67)), ("blue flower", (133, 128, 177)),
    ("bluish green", (103, 189, 170)), ("orange", (214, 126, 44)),
    ("purplish blue", (80, 91, 166)), ("moderate red", (193, 90, 99)),
    ("purple", (94, 60, 108)), ("yellow green", (157, 188, 64)),
    ("orange yellow", (224, 163, 46)), ("blue", (56, 61, 150)), ("green", (70, 148, 73)),
    ("red", (175, 54, 60)), ("yellow", (231, 199, 31)), ("magenta", (187, 86, 149)),
    ("cyan", (8, 133, 161)), ("white", (243, 243, 242)), ("neutral 8", (200, 200, 200)),
    ("neutral 6.5", (160, 160, 160)), ("neutral 5", (122, 122, 121)),
    ("neutral 3.5", (85, 85, 85)), ("black", (52, 52, 52)),
]
PRIMARY_COLOURS = [("red", (255, 0, 0)), ("green", (0, 255, 0)), ("blue", (0, 0, 255)),
                   ("cyan", (0, 255, 255)), ("magenta", (255, 0, 255)),
                   ("yellow", (255, 255, 0))]
GAMUT_SATURATIONS = (1.0, 0.75, 0.5)


def _fill(img: np.ndarray, rect, value) -> None:
    x, y, w, h = rect
    img[y:y + h, x:x + w] = value


def _supersample(w: int, h: int, n: int, fn) -> np.ndarray:
    """Mean of fn over n x n sub-pixels; fn gets float coordinate grids and returns code values."""
    acc = np.zeros((h, w))
    for sy in range(n):
        for sx in range(n):
            xs = (np.arange(w)[None, :] + (sx + 0.5) / n) * np.ones((h, 1))
            ys = (np.arange(h)[:, None] + (sy + 0.5) / n) * np.ones((1, w))
            acc += fn(xs, ys)
    return acc / (n * n)


def build_master() -> tuple[np.ndarray, list[dict]]:
    """The combined test image and the list of its features with rectangles and values.

    Each region is computed in floating point and rounded to 8 bit exactly once.
    """
    img = np.full((H, W, 3), BG, np.uint8)
    feats: list[dict] = []

    def feat(name: str, kind: str, rect, **extra) -> None:
        feats.append({"name": name, "kind": kind, "rect": list(rect), **extra})

    # Tone wedges and ramps
    steps = []
    for i in range(21):
        v = int(round(i * 255 / 20))
        _fill(img, (i * 192, 240, 192, 480), v)
        steps.append({"rect": [i * 192, 240, 192, 480], "value": v})
    feat("wedge21", "wedge", (0, 240, W, 480), items=steps)
    steps = []
    for i in range(64):
        v = int(round(i * 255 / 63))
        _fill(img, (i * 63, 740, 63, 160), v)
        steps.append({"rect": [i * 63, 740, 63, 160], "value": v})
    feat("wedge64", "wedge", (0, 740, W, 160), items=steps)
    x = np.arange(W) / (W - 1)
    for name, y0, h, lo, hi in (("ramp_full", 920, 160, 0, 255), ("ramp_dark", 1100, 100, 0, 64),
                                ("ramp_bright", 1220, 100, 191, 255)):
        row = np.rint(lo + x * (hi - lo)).astype(np.uint8)
        img[y0:y0 + h] = row[None, :, None]
        feat(name, "ramp", (0, y0, W, h), lo=lo, hi=hi)

    # Colour chart, 6 x 4 patches
    items = []
    for i, (pname, rgb) in enumerate(CHART):
        rect = (60 + (i % 6) * 220, 1400 + (i // 6) * 170, 200, 150)
        _fill(img, rect, rgb)
        items.append({"name": pname, "rect": list(rect), "rgb": list(rgb)})
    feat("chart24", "chart", (60, 1400, 1300, 660), items=items)

    # HaldCLUT level 8, one pixel per node entry
    side = HALD_LEVEL ** 3
    img[1400:1400 + side, 1420:1420 + side] = hald_identity(HALD_LEVEL)
    feat("hald8", "hald", (1420, 1400, side, side), level=HALD_LEVEL,
         order="red fastest, then green, then blue; value = round(node * 255 / 63)")

    # Saturated colours: primaries and secondaries at three saturations around mid grey
    items = []
    for row, s in enumerate(GAMUT_SATURATIONS):
        for col, (cname, prim) in enumerate(PRIMARY_COLOURS):
            rgb = [int(round(128 + s * (c - 128))) for c in prim]
            rect = (2040 + col * 320, 1400 + row * 210, 300, 190)
            _fill(img, rect, rgb)
            items.append({"name": cname, "saturation": s, "rect": list(rect), "rgb": rgb})
    feat("gamut18", "gamut", (2040, 1400, 1900, 610), items=items)

    # Edge and halo targets, row 1
    y0, s = 2100, 440
    dark = (60, y0, 640, s)
    _fill(img, dark, 20)
    items = []
    for i, v in enumerate((36, 52, 68, 84)):
        r = (dark[0] + 40 + i * 150, y0 + 180, 80, 80)
        _fill(img, r, v)
        items.append({"rect": list(r), "value": v})
    feat("dark_region", "region", dark, value=20, items=items)
    bright = (760, y0, 640, s)
    _fill(img, bright, 235)
    items = []
    for i, v in enumerate((219, 203, 187, 171)):
        r = (bright[0] + 40 + i * 150, y0 + 180, 80, 80)
        _fill(img, r, v)
        items.append({"rect": list(r), "value": v})
    feat("bright_region", "region", bright, value=235, items=items)
    _fill(img, (1460, y0, 220, s), 15)
    _fill(img, (1680, y0, 220, s), 240)
    feat("hard_edge", "edge", (1460, y0, s, s), low=15, high=240)

    t = np.deg2rad(5.0)
    cov = _supersample(s, s, 8, lambda xs, ys: np.where(
        (xs - s / 2) * np.cos(t) - (ys - s / 2) * np.sin(t) > 0, 190.0, 60.0))
    img[y0:y0 + s, 1960:1960 + s] = np.rint(cov).astype(np.uint8)[..., None]
    feat("slanted_edge", "edge", (1960, y0, s, s), low=60, high=190, angle_deg=5.0)

    def star(xs, ys):
        dx, dy = xs - s / 2, ys - s / 2
        inside = dx * dx + dy * dy <= (s / 2) ** 2
        spoke = np.sin(32 * np.arctan2(dy, dx)) > 0
        return np.where(inside, np.where(spoke, 240.0, 15.0), float(BG))
    img[y0:y0 + s, 2460:2460 + s] = np.rint(_supersample(s, s, 4, star)).astype(np.uint8)[..., None]
    feat("siemens_star", "star", (2460, y0, s, s), spokes=32, low=15, high=240)

    for name, x0, bgv, fgv in (("lines_dark_on_light", 2960, 240, 15),
                               ("lines_light_on_dark", 3460, 15, 240)):
        _fill(img, (x0, y0, s, s), bgv)
        widths = (1, 2, 3, 4, 6)
        for i, wd in enumerate(widths):
            for k in range(3):
                _fill(img, (x0 + 40 + k * 5 * wd, y0 + 20 + i * 80, wd, 60), fgv)
        feat(name, "lines", (x0, y0, s, s), widths_px=list(widths), low=min(bgv, fgv),
             high=max(bgv, fgv))

    # Noise patches and contrast steps, row 2
    rng = np.random.default_rng(94)
    for name, x0, mean, sigma, chroma in (("noise_luma4", 60, BG, 4, False),
                                          ("noise_luma10", 400, BG, 10, False),
                                          ("noise_rgb8", 740, BG, 8, True),
                                          ("noise_dark6", 1080, 40, 6, False)):
        shape = (360, 300, 3) if chroma else (360, 300, 1)
        patch = np.rint(mean + sigma * rng.standard_normal(shape))
        img[2600:2960, x0:x0 + 300] = np.clip(patch, 0, 255).astype(np.uint8)
        feat(name, "noise", (x0, 2600, 300, 360), mean=mean, sigma=sigma,
             independent_channels=chroma)
    items = []
    for i, c in enumerate((4, 8, 16, 32, 64, 128)):
        r = (1460 + i * 260, 2660, 240, 240)
        _fill(img, (r[0], r[1], 120, 240), BG - c // 2)
        _fill(img, (r[0] + 120, r[1], 120, 240), BG + c // 2)
        items.append({"rect": list(r), "contrast": c, "low": BG - c // 2, "high": BG + c // 2})
    feat("contrast_steps", "edge_steps", (1460, 2660, 1540, 240), items=items)
    return img, feats


MASTER_LABEL = {"rect": [40, 20, 1560, 180], "fontsize": 150}
MASTER_CODE = {"x": 1680, "y": 50, "block_w": 56, "block_h": 120, "plate": [1640, 20, 1048, 180]}
HALD12_LABEL = {"rect": [30, 20, 1000, 160], "fontsize": 110}
HALD12_CODE = {"x": 1120, "y": 50, "block_w": 32, "block_h": 100, "plate": [1100, 20, 616, 160]}
HALD12_STRIP = 200


def build_hald12() -> tuple[np.ndarray, list[dict]]:
    """Level 12 HaldCLUT under a 200 px strip that holds the ID."""
    side = HALD12_LEVEL ** 3
    img = np.full((HALD12_STRIP + side, side, 3), BG, np.uint8)
    img[HALD12_STRIP:] = hald_identity(HALD12_LEVEL)
    n = HALD12_LEVEL ** 2
    feats = [{"name": "hald12", "kind": "hald", "rect": [0, HALD12_STRIP, side, side],
              "level": HALD12_LEVEL,
              "order": f"red fastest, then green, then blue; value = round(node * 255 / {n - 1})"}]
    return img, feats


LAYOUTS = {
    "master": {"build": build_master, "label": MASTER_LABEL, "code": MASTER_CODE},
    "hald12": {"build": build_hald12, "label": HALD12_LABEL, "code": HALD12_CODE},
}


# --- ID marks ------------------------------------------------------------------------------------

def code_bits(index: int) -> list[int]:
    return list(CODE_PREFIX) + [(index >> (CODE_BITS - 1 - i)) & 1 for i in range(CODE_BITS)]


def stamp_id(img: np.ndarray, layout: dict, label: str, index: int) -> None:
    """Draws the ID text and the block code into the top strip of `img` in place."""
    lx, ly, lw, lh = layout["label"]["rect"]
    size = layout["label"]["fontsize"]
    px, py, pw, ph = layout["code"]["plate"]
    strip = Image.fromarray(img[:ly + lh + 20].copy())
    draw = ImageDraw.Draw(strip)
    draw.rectangle([lx, ly, lx + lw - 1, ly + lh - 1], fill=(255, 255, 255))
    draw.rectangle([px, py, px + pw - 1, py + ph - 1], fill=(255, 255, 255))
    font = ImageFont.load_default(size=size)
    while size > 20 and draw.textlength(label, font=font) > lw - 40:
        size -= 4
        font = ImageFont.load_default(size=size)
    draw.text((lx + 20, ly + lh // 2), label, fill=(0, 0, 0), font=font, anchor="lm")
    c = layout["code"]
    for i, bit in enumerate(code_bits(index)):
        x = c["x"] + i * c["block_w"]
        draw.rectangle([x, c["y"], x + c["block_w"] - 1, c["y"] + c["block_h"] - 1],
                       fill=(0, 0, 0) if bit else (255, 255, 255))
    img[:strip.height] = np.asarray(strip)


def read_id(img: np.ndarray, layout: dict) -> int | None:
    """Reads the block code back; None if the start marker is not found."""
    c = layout["code"]
    bits = []
    for i in range(len(CODE_PREFIX) + CODE_BITS):
        x = c["x"] + i * c["block_w"] + c["block_w"] // 2
        y = c["y"] + c["block_h"] // 2
        cell = img[y - 4:y + 5, x - 4:x + 5].astype(np.float64).mean()
        bits.append(1 if cell < 128 else 0)
    if tuple(bits[:len(CODE_PREFIX)]) != CODE_PREFIX:
        return None
    return int("".join(str(b) for b in bits[len(CODE_PREFIX):]), 2)


# --- Writing -------------------------------------------------------------------------------------

def save(path: Path, arr: np.ndarray, fmt: str, icc: bytes) -> None:
    image = Image.fromarray(arr, "RGB")
    if fmt == "jpeg":
        image.save(path, "JPEG", quality=100, subsampling=0, icc_profile=icc)
    else:
        image.save(path, "PNG", compress_level=6, icc_profile=icc)


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def generate(out: Path, fmt: str, blocks: set[str], base_only: bool, say) -> dict:
    cells = [] if base_only else [c for c in plan() if c["block"] in blocks]
    built = {name: spec["build"]() for name, spec in LAYOUTS.items()}
    profiles = {name: icc_profile(name) for name in PRIMARIES}
    ext = {"jpeg": "jpg", "png": "png"}
    (out / "base").mkdir(parents=True, exist_ok=True)
    manifest = {
        "tool": PROG, "manifest_version": VERSION,
        "note": "Synthetic images, 8 bit sRGB unless profile says otherwise; every region is "
                "computed in floating point and rounded once.",
        "layouts": {}, "base": [], "images": [],
    }
    for name, (arr, feats) in built.items():
        spec = LAYOUTS[name]
        manifest["layouts"][name] = {
            "size": [arr.shape[1], arr.shape[0]], "background": BG, "features": feats,
            "id_label": spec["label"], "id_code": {**spec["code"], "bits": CODE_BITS,
                                                    "prefix": list(CODE_PREFIX),
                                                    "black_is_one": True},
        }
    for name, (arr, _) in built.items():
        img = arr.copy()
        stamp_id(img, LAYOUTS[name], f"BASE {name}", 0)
        for f in ("png", "jpeg"):
            path = out / "base" / f"{name}.{ext[f]}"
            save(path, img, f, profiles["sRGB"])
            manifest["base"].append({"file": f"base/{path.name}", "layout": name,
                                     "profile": "sRGB", "index": 0, "sha256": sha256(path)})
    say(f"base     {len(manifest['base'])} files in {out / 'base'}")
    if cells:
        (out / "images").mkdir(exist_ok=True)
    formats = ["jpeg", "png"] if fmt == "both" else [fmt]
    for block in sorted({c["block"] for c in cells}):
        count = 0
        for cell in (c for c in cells if c["block"] == block):
            img = built[cell["layout"]][0].copy()
            stamp_id(img, LAYOUTS[cell["layout"]], cell["label"], cell["index"])
            record = {**cell, "files": []}
            for f in formats:
                path = out / "images" / f"{cell['file']}.{ext[f]}"
                save(path, img, f, profiles[cell["profile"]])
                record["files"].append({"file": f"images/{path.name}", "format": f,
                                        "bytes": path.stat().st_size, "sha256": sha256(path)})
            manifest["images"].append(record)
            count += 1
        say(f"block {block}  {count} images")
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1, ensure_ascii=False) + "\n",
                                       encoding="utf-8")
    return manifest


def print_list(stream) -> None:
    for c in plan():
        what = ", ".join(
            f"{e['name']} ({e['name_de']}) {fmt_value(e['value'])}" if e["kind"] == "slider"
            else f"filter {e['name']} ({e['name_de']})" for e in c["edits"])
        print(f"{c['id']:<4} {c['profile']:<10} {what}", file=stream)


def main(argv: list[str]) -> int:
    if any(a in ("-h", "--help") for a in argv):
        print(HELP, end="")
        return 0
    fmt, blocks, base_only, list_only, out = "jpeg", set("ABCD"), False, False, None
    args = list(argv)
    try:
        while args:
            a = args.pop(0)
            if a == "--format":
                fmt = args.pop(0)
                if fmt not in ("jpeg", "png", "both"):
                    raise ValueError(f"unknown format '{fmt}'")
            elif a == "--only":
                blocks = set(args.pop(0).upper().replace(",", ""))
                if not blocks <= set("ABCD") or not blocks:
                    raise ValueError("--only takes the letters A, B, C and D")
            elif a == "--base-only":
                base_only = True
            elif a == "--list":
                list_only = True
            elif a.startswith("-"):
                raise ValueError(f"unknown option '{a}'")
            elif out is None:
                out = Path(a).expanduser()
            else:
                raise ValueError("only one output directory is allowed")
        if list_only:
            print_list(sys.stdout)
            return 0
        if out is None:
            raise ValueError("an output directory is required")
    except (ValueError, IndexError) as error:
        print(f"{PROG}: error: {error if isinstance(error, ValueError) else 'missing value'}",
              file=sys.stderr)
        print(f"Try '{PROG} --help'.", file=sys.stderr)
        return 2
    try:
        manifest = generate(out, fmt, blocks, base_only, print)
    except OSError as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1
    total = sum(f["bytes"] for r in manifest["images"] for f in r["files"])
    print(f"Wrote {len(manifest['images'])} series images ({total / 1e6:.0f} MB) and "
          f"manifest.json to {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
