#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Analysis tool for the slider measurement series (milestone M3): steps `measure` and `fit`.

`measure` reads the edited images that came back from the Photos app, finds each one in the manifest by its
ID code, and measures every test target in the edited image and in its original. All values are
in linear sRGB; Display P3 images are converted without clipping. `fit` fits closed-form models of
the global sliders to those measurements. See docs/entwicklung/messreihe.md for the procedure.

The script is one file on purpose: it runs as `python3 -I`, which cannot import siblings. The
layout geometry comes from the manifest; only a few tiny helpers are repeated from testbilder.py.
"""

from __future__ import annotations

import os

# One image per worker process: keep the numeric libraries from adding threads of their own.
for _name in ("OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ.setdefault(_name, "1")

import concurrent.futures as cf  # noqa: E402
import json  # noqa: E402
import multiprocessing as mp  # noqa: E402
import struct  # noqa: E402
import sys  # noqa: E402
import time  # noqa: E402
from pathlib import Path  # noqa: E402

import numpy as np  # noqa: E402
from PIL import Image  # noqa: E402

PROG = "auswertung.py"
SCHEMA_VERSION = 1
SUFFIXES = {".jpg", ".jpeg", ".png"}
CODE_CELL_RADIUS = 4  # the code cell value is the mean of a 9 x 9 pixel square
MIN_CODE_CONTRAST = 8.0  # codes between the black and the white prefix cell, else "no code"
BG_MARGIN = 10  # px kept away from every target when picking the vignette pixels
PLATEAU = (70.0, 200.0)  # px from the edge where the plateau levels are taken
NEAR = 70.0  # px from the edge searched for overshoot and undershoot
STAR_RADII = (20, 40, 80, 120, 160, 200)
ESF_HALF = 100  # px on each side of the edge kept in the output
VIGNETTE_BINS = 40
SECTORS = 8
SECTOR_RADIUS_BINS = 4

HELP = f"""Usage: {PROG} measure --manifest FILE --out DIR [--jobs N] RESULT_PATH...
       {PROG} fit MESSWERTE_JSON [--out FILE] [--plots DIR]

measure: measures the test targets in edited images and in their originals; images are matched
to the manifest by the ID code in the top strip.
fit: fits the global slider models to the measurements and prints the errors in 8-bit code steps.

Examples:
  Measure all results of an export folder:
    python3 -I bench/messreihe/{PROG} measure --manifest ~/Bilder/fructus-messreihe/manifest.json \\
        --out ~/Bilder/fructus-messreihe/auswertung/messwerte ~/Bilder/fructus-messreihe/export
  Fit the models, write the characteristic curves and the plots:
    python3 -I bench/messreihe/{PROG} fit messwerte/messwerte.json --out kennlinien.json \\
        --plots plots

Options:
  --manifest FILE  measure: manifest.json written by testbilder.py
  --out DIR|FILE   measure: folder for messwerte.json and lut/ (created)
                   fit: kennlinien.json to write (default: only print the table)
  --jobs N         measure: worker processes, one image each (default: number of CPUs)
  --plots DIR      fit: write tone.png, colour.png and warmth.png there
  -h, --help       show this help; `--help all` adds what is measured and fitted

Files without a readable ID code are named on stderr as skipped and otherwise ignored.
Exit status: 0 done, 1 error, 2 usage error.
Docs: docs/entwicklung/messreihe.md
"""

HELP_ALL = """
Output:
  DIR/messwerte.json   schema version 1; per ID: file, original, block, edits, size, profile of
                       the original and of the result, and per target `in` and `out`
  DIR/lut/ID_in.npy    HaldCLUT node values, float16, shape (n, n, n, 3), indexed [b, g, r];
  DIR/lut/ID_out.npy   raw code values of the decoded file, so P3 results stay in P3

Colour: 8-bit decode, embedded ICC read (name contains "P3" means Display P3, else sRGB), sRGB
curve removed, P3 converted to linear sRGB primaries (D65) without clipping. Y is the luminance
with sRGB weights. Averages are taken over the central 50 % of a patch unless stated.

Targets: wedge21 wedge64 (item mean and std), ramp_* (256 bins, code count of the green
channel), chart24 gamut18 (RGB, Oklab, Oklch), hald8 hald12 (grey diagonal; full node table in
lut/), dark_region bright_region (background, patches, profile), hard_edge slanted_edge
(edge spread function, plateaus, overshoot, 10-90 % rise), siemens_star (ring contrast),
lines_* (contrast per width), noise_*, contrast_steps, background (vignette bins and sectors;
pixels whose original is flat grey, at least 10 px from every target, below the top strip).

fit models (wedge64, chart24, gamut18 only): EXP lin * 2^(v/50); BLK (Y-b)/(1-b); CON
x' = x + c*x(1-x)(2x-1) with x = sqrt(Y); BRT+ x = Y^(1/2.6), shape x(1-x)(1+2.6x); BRT- best
cubic per image; SAT-, SAT+ and VIB as m + s*(lin - m) with m the linear RGB mean; WRM and TNT as
Oklab shifts and the best diagonal gain; order of two sliders; Display P3 against sRGB.
"""

# --- Colour --------------------------------------------------------------------------------------

D65_XY = (0.3127, 0.3290)
PRIMARIES = {
    "sRGB": ((0.640, 0.330), (0.300, 0.600), (0.150, 0.060)),
    "Display P3": ((0.680, 0.320), (0.265, 0.690), (0.150, 0.060)),
}
YW = np.array([0.2126, 0.7152, 0.0722], np.float64)
OKLAB_M1 = np.array([[0.4122214708, 0.5363325363, 0.0514459929],
                     [0.2119034982, 0.6806995451, 0.1073969566],
                     [0.0883024619, 0.2817188376, 0.6299787005]])
OKLAB_M2 = np.array([[0.2104542553, 0.7936177850, -0.0040720468],
                     [1.9779984951, -2.4285922050, 0.4505937099],
                     [0.0259040371, 0.7827717662, -0.8086757660]])


def _rgb_to_xyz(name: str) -> np.ndarray:
    cols = np.array([[x / y, 1.0, (1 - x - y) / y] for x, y in PRIMARIES[name]]).T
    white = np.array([D65_XY[0] / D65_XY[1], 1.0, (1 - sum(D65_XY)) / D65_XY[1]])
    return cols * np.linalg.solve(cols, white)


P3_TO_SRGB = (np.linalg.inv(_rgb_to_xyz("sRGB")) @ _rgb_to_xyz("Display P3")).astype(np.float32)
_t = np.arange(256) / 255.0
SRGB_LUT = np.where(_t <= 0.04045, _t / 12.92, ((_t + 0.055) / 1.055) ** 2.4).astype(np.float32)
YW32 = YW.astype(np.float32)


def detect_profile(icc: bytes | None) -> str:
    """`Display P3` if the profile description contains "P3", else `sRGB` (also without ICC)."""
    if not icc:
        return "sRGB"
    try:
        count = struct.unpack(">I", icc[128:132])[0]
        text = b""
        for i in range(count):
            sig, off, size = struct.unpack(">4sII", icc[132 + 12 * i:144 + 12 * i])
            if sig == b"desc":
                text = icc[off:off + size]
                break
    except struct.error:
        text = icc[:512]
    return "Display P3" if b"P3" in text.replace(b"\0", b"") else "sRGB"


def oklab(rgb: np.ndarray) -> np.ndarray:
    """Oklab L, a, b of linear sRGB (Ottosson); out-of-range values pass through the cube root."""
    return np.cbrt(np.asarray(rgb, np.float64) @ OKLAB_M1.T) @ OKLAB_M2.T


def oklch(lab: np.ndarray) -> np.ndarray:
    lab = np.asarray(lab)
    return np.stack([lab[..., 0], np.hypot(lab[..., 1], lab[..., 2]),
                     np.degrees(np.arctan2(lab[..., 2], lab[..., 1])) % 360.0], axis=-1)


class Pic:
    """A decoded 8-bit image that hands out linear sRGB crops on demand."""

    def __init__(self, arr: np.ndarray, profile: str):
        self.arr, self.profile = arr, profile

    @property
    def size(self) -> list[int]:
        return [self.arr.shape[1], self.arr.shape[0]]

    def lin(self, codes: np.ndarray) -> np.ndarray:
        out = SRGB_LUT[codes]
        return out @ P3_TO_SRGB.T if self.profile == "Display P3" else out

    def rgb(self, x: int, y: int, w: int, h: int) -> np.ndarray:
        return self.lin(self.arr[y:y + h, x:x + w])

    def y(self, x: int, y: int, w: int, h: int) -> np.ndarray:
        return self.rgb(x, y, w, h) @ YW32

    def codes(self, x: int, y: int, w: int, h: int) -> np.ndarray:
        return self.arr[y:y + h, x:x + w]


def open_pic(path: Path, sizes: dict[tuple[int, int], str] | None = None) -> Pic | None:
    """Decodes `path`; None if it is no image or (given `sizes`) matches no layout size."""
    try:
        with Image.open(path) as im:
            if sizes is not None and im.size not in sizes:
                return None
            profile = detect_profile(im.info.get("icc_profile"))
            return Pic(np.asarray(im.convert("RGB")), profile)
    except (OSError, ValueError, Image.DecompressionBombError):
        return None


# --- Helpers -------------------------------------------------------------------------------------

def rd(value, digits: int = 6):
    """Rounds numbers and arrays for JSON; NaN and infinity become null."""
    a = np.round(np.asarray(value, np.float64), digits)
    if a.ndim == 0:
        return float(a) if np.isfinite(a) else None
    return np.where(np.isfinite(a), a, None).tolist()


def central(rect) -> tuple[int, int, int, int]:
    x, y, w, h = rect
    return x + w // 4, y + h // 4, w // 2, h // 2


def stats(lin: np.ndarray) -> dict:
    """Mean and std per channel and of Y, over all pixels of a linear crop."""
    flat = lin.reshape(-1, 3)
    y = flat @ YW32
    return {"mean": flat.mean(0, dtype=np.float64), "std": flat.std(0, dtype=np.float64),
            "y": float(y.mean(dtype=np.float64)), "y_std": float(y.std(dtype=np.float64))}


def bilinear(img: np.ndarray, xs: np.ndarray, ys: np.ndarray) -> np.ndarray:
    """Samples a 2-D array at float pixel-index coordinates."""
    x0 = np.clip(np.floor(xs).astype(np.intp), 0, img.shape[1] - 2)
    y0 = np.clip(np.floor(ys).astype(np.intp), 0, img.shape[0] - 2)
    fx, fy = xs - x0, ys - y0
    return (img[y0, x0] * (1 - fx) * (1 - fy) + img[y0, x0 + 1] * fx * (1 - fy)
            + img[y0 + 1, x0] * (1 - fx) * fy + img[y0 + 1, x0 + 1] * fx * fy)


# --- Targets -------------------------------------------------------------------------------------

def m_wedge(pic: Pic, feat: dict, _bg) -> dict:
    rows = [stats(pic.rgb(*central(it["rect"]))) for it in feat["items"]]
    return {"mean": rd([r["mean"] for r in rows]), "std": rd([r["std"] for r in rows]),
            "y": rd([r["y"] for r in rows]), "y_std": rd([r["y_std"] for r in rows])}


def m_ramp(pic: Pic, feat: dict, _bg) -> dict:
    x, y, w, h = feat["rect"]
    col = pic.rgb(x, y + h // 4, w, h // 2).mean(axis=0, dtype=np.float64)  # (w, 3)
    edges = np.rint(np.linspace(0, w, 257)).astype(np.intp)
    bins = np.add.reduceat(col, edges[:-1], axis=0) / np.diff(edges)[:, None]
    green = pic.codes(x, y + h // 2, w, 1)[0, :, 1]
    distinct = np.unique(green)
    return {"bin_rgb": rd(bins), "bin_y": rd(bins @ YW),
            "green_codes": int(len(distinct)),
            "max_code_gap": int(np.diff(distinct).max()) if len(distinct) > 1 else 0,
            "max_neighbour_step": int(np.abs(np.diff(green.astype(np.int16))).max())}


def m_patches(pic: Pic, feat: dict, _bg) -> dict:
    rgb = np.array([stats(pic.rgb(*central(it["rect"])))["mean"] for it in feat["items"]])
    lab = oklab(rgb)
    return {"rgb": rd(rgb), "y": rd(rgb @ YW), "lab": rd(lab), "lch": rd(oklch(lab))}


def m_hald(pic: Pic, feat: dict, _bg) -> dict:
    x, y, side, _ = feat["rect"]
    n = feat["level"] ** 2
    raw = pic.codes(x, y, side, side).reshape(n, n, n, 3)  # indexed [b, g, r]
    diag = raw[np.arange(n), np.arange(n), np.arange(n)]
    lin = pic.lin(diag)
    return {"level": feat["level"], "nodes": n, "diag_raw": rd(diag.astype(np.float64), 1),
            "diag_rgb": rd(lin), "diag_y": rd(lin @ YW32),
            "_lut": raw.astype(np.float16)}


def m_region(pic: Pic, feat: dict, _bg) -> dict:
    rx, ry, rw, rh = feat["rect"]
    lin = pic.rgb(rx, ry, rw, rh)
    mask = np.ones((rh, rw), bool)
    for it in feat["items"]:
        x, y, w, h = it["rect"]
        mask[max(0, y - ry - 60):y - ry + h + 60, max(0, x - rx - 60):x - rx + w + 60] = False
    bg = lin[mask].mean(0, dtype=np.float64)
    patches = [stats(pic.rgb(*central(it["rect"]))) for it in feat["items"]]
    first = feat["items"][0]["rect"]
    cy = first[1] + first[3] // 2
    profile = pic.y(rx, cy - 5, rw, 11).mean(axis=0, dtype=np.float64)  # 11 rows, 1 px steps
    return {"bg_rgb": rd(bg), "bg_y": rd(bg @ YW),
            "patch_rgb": rd([p["mean"] for p in patches]), "patch_y": rd([p["y"] for p in patches]),
            "profile_y": rd(profile)}


def edge_stats(pos: np.ndarray, esf: np.ndarray) -> dict:
    """Plateaus, overshoot, undershoot (% of the step) and 10-90 % rise width of a rising edge."""
    a, b = PLATEAU
    low = float(np.nanmedian(esf[(pos >= -b) & (pos <= -a)]))
    high = float(np.nanmedian(esf[(pos >= a) & (pos <= b)]))
    step = high - low
    out = {"low": rd(low), "high": rd(high), "step": rd(step),
           "overshoot_pct": None, "undershoot_pct": None, "rise_10_90_px": None}
    if not step > 1e-6:
        return out
    out["overshoot_pct"] = rd((np.nanmax(esf[(pos >= 0) & (pos < NEAR)]) - high) / step * 100, 3)
    out["undershoot_pct"] = rd((low - np.nanmin(esf[(pos >= -NEAR) & (pos < 0)])) / step * 100, 3)
    win = np.abs(pos) <= 40
    p, v = pos[win], esf[win]

    def crossing(level: float, start: int) -> tuple[float, int] | None:
        hit = np.nonzero(v[start:] >= level)[0]
        if len(hit) == 0 or hit[0] + start == 0:
            return None
        i = hit[0] + start
        return float(p[i - 1] + (level - v[i - 1]) / (v[i] - v[i - 1]) * (p[i] - p[i - 1])), i

    first = crossing(low + 0.1 * step, 0)
    second = crossing(low + 0.9 * step, first[1]) if first else None
    if first and second:
        out["rise_10_90_px"] = rd(second[0] - first[0], 3)
    return out


def esf_window(pos: np.ndarray, esf: np.ndarray) -> dict:
    sel = np.abs(pos) <= ESF_HALF
    return {"pos0": rd(pos[sel][0], 3), "dpos": rd(pos[1] - pos[0], 3), "esf": rd(esf[sel])}


def m_edge(pic: Pic, feat: dict, _bg) -> dict:
    x, y, w, h = feat["rect"]
    yy = pic.y(x, y + h // 4, w, h // 2).astype(np.float64)
    if "angle_deg" not in feat:  # vertical edge in the middle of the rectangle
        pos = np.arange(w) + 0.5 - w / 2
        esf = yy.mean(axis=0)
    else:  # ISO 12233 style: project onto the edge normal, 0.25 px bins
        t = np.deg2rad(feat["angle_deg"])
        px = (np.arange(w) + 0.5 - w / 2)[None, :]
        py = (np.arange(yy.shape[0]) + h // 4 + 0.5 - h / 2)[:, None]
        d = px * np.cos(t) - py * np.sin(t)
        half = 240.0
        idx = np.floor((d + half) / 0.25).astype(np.intp).ravel()
        count = int(2 * half / 0.25)
        n = np.bincount(idx, minlength=count)[:count]
        s = np.bincount(idx, weights=yy.ravel(), minlength=count)[:count]
        with np.errstate(invalid="ignore", divide="ignore"):
            esf = np.where(n > 0, s / np.maximum(n, 1), np.nan)
        pos = -half + (np.arange(count) + 0.5) * 0.25
    return {**edge_stats(pos, esf), **esf_window(pos, esf)}


def m_star(pic: Pic, feat: dict, _bg) -> dict:
    x, y, w, h = feat["rect"]
    yy = pic.y(x, y, w, h).astype(np.float64)
    spokes = feat.get("spokes", 32)
    rings = []
    for r in STAR_RADII:
        n = int(np.ceil(2 * np.pi * r * 4))
        th = (np.arange(n) + 0.5) / n * 2 * np.pi
        v = bilinear(yy, w / 2 + r * np.cos(th) - 0.5, h / 2 + r * np.sin(th) - 0.5)
        lo, hi = float(v.min()), float(v.max())
        p1, p99 = np.percentile(v, [1, 99])
        amp = 2 * abs(np.sum(v * np.exp(-1j * spokes * th))) / n
        rings.append({"radius_px": r, "michelson": (hi - lo) / (hi + lo),
                      "michelson_p": (p99 - p1) / (p99 + p1),
                      "michelson_h": np.pi / 4 * amp / v.mean(),  # square-wave fundamental
                      "min": lo, "max": hi})
    return {"rings": [{k: (v if k == "radius_px" else rd(v)) for k, v in r.items()}
                      for r in rings]}


def m_lines(pic: Pic, feat: dict, _bg) -> dict:
    x0, y0, _, _ = feat["rect"]
    out = []
    for i, wd in enumerate(feat["widths_px"]):  # geometry of testbilder.py: three lines, pitch 5 wd
        xa, xb = x0 + 40 - 6, x0 + 40 + 11 * wd + 6
        prof = pic.y(xa, y0 + 20 + i * 80 + 15, xb - xa, 30).mean(axis=0, dtype=np.float64)
        hi, lo = float(prof.max()), float(prof.min())
        out.append({"width_px": wd, "michelson": rd((hi - lo) / (hi + lo)), "max": rd(hi),
                    "min": rd(lo)})
    return {"widths": out}


def m_noise(pic: Pic, feat: dict, _bg) -> dict:
    x, y, w, h = feat["rect"]
    m = 10  # keep the JPEG ringing of the border out
    lin = pic.rgb(x + m, y + m, w - 2 * m, h - 2 * m)
    st = stats(lin)
    codes = pic.codes(x + m, y + m, w - 2 * m, h - 2 * m).reshape(-1, 3)
    out = {"mean": rd(st["mean"]), "std": rd(st["std"]), "y": rd(st["y"]), "y_std": rd(st["y_std"]),
           "code_mean": rd(codes.mean(0, dtype=np.float64)),
           "code_std": rd(codes.std(0, dtype=np.float64))}
    if feat.get("independent_channels"):
        lab = oklab(lin.reshape(-1, 3))
        out["lab_a_std"], out["lab_b_std"] = rd(lab[:, 1].std()), rd(lab[:, 2].std())
    return out


def m_steps(pic: Pic, feat: dict, _bg) -> dict:
    items = []
    for it in feat["items"]:
        x, y, w, h = it["rect"]
        half = w // 2
        lin = pic.rgb(x, y + h // 4, w, h // 2)
        yy = (lin @ YW32).mean(axis=0, dtype=np.float64)
        q = half // 4
        lo_rgb = lin[:, q:half - q].mean((0, 1), dtype=np.float64)
        hi_rgb = lin[:, half + q:w - q].mean((0, 1), dtype=np.float64)
        lo, hi = yy[q:half - q].mean(), yy[half + q:w - q].mean()
        step = hi - lo
        over = under = None
        if step > 1e-6:
            over = rd((yy[half:half + 30].max() - hi) / step * 100, 3)
            under = rd((lo - yy[half - 30:half].min()) / step * 100, 3)
        items.append({"contrast": it["contrast"], "low_rgb": rd(lo_rgb), "high_rgb": rd(hi_rgb),
                      "low_y": rd(lo), "high_y": rd(hi), "overshoot_pct": over,
                      "undershoot_pct": under})
    return {"items": items}


MEASURES = {"wedge": m_wedge, "ramp": m_ramp, "chart": m_patches, "gamut": m_patches,
            "hald": m_hald, "region": m_region, "edge": m_edge, "star": m_star,
            "lines": m_lines, "noise": m_noise, "edge_steps": m_steps}


def background_mask(orig: Pic, layout: dict) -> tuple[np.ndarray, np.ndarray]:
    """Row and column indices of the flat-grey pixels of the original, clear of every target."""
    mask = np.all(orig.arr == layout["background"], axis=2)
    mask[:240] = False
    for rect in [f["rect"] for f in layout["features"]] + [layout["id_label"]["rect"],
                                                          layout["id_code"]["plate"]]:
        x, y, w, h = rect
        mask[max(0, y - BG_MARGIN):y + h + BG_MARGIN, max(0, x - BG_MARGIN):x + w + BG_MARGIN] = 0
    return np.nonzero(mask)


def m_background(pic: Pic, idx: tuple[np.ndarray, np.ndarray]) -> dict:
    """Mean Y of the flat background over the normalised radius and over angular sectors."""
    ys, xs = idx
    height, width = pic.arr.shape[:2]
    yv = pic.lin(pic.arr[ys, xs]) @ YW32
    dx, dy = xs + 0.5 - width / 2, ys + 0.5 - height / 2
    r = np.hypot(dx, dy) / (np.hypot(width, height) / 2)
    rb = np.minimum((r * VIGNETTE_BINS).astype(np.intp), VIGNETTE_BINS - 1)
    n = np.bincount(rb, minlength=VIGNETTE_BINS)
    s = np.bincount(rb, weights=yv, minlength=VIGNETTE_BINS)
    sector = np.minimum(((np.arctan2(dy, dx) + np.pi) / (np.pi / 4)).astype(np.intp), SECTORS - 1)
    cell = (np.minimum((r * SECTOR_RADIUS_BINS).astype(np.intp), SECTOR_RADIUS_BINS - 1) * SECTORS
            + sector)
    cn = np.bincount(cell, minlength=SECTOR_RADIUS_BINS * SECTORS)
    cs = np.bincount(cell, weights=yv, minlength=SECTOR_RADIUS_BINS * SECTORS)
    with np.errstate(invalid="ignore", divide="ignore"):
        return {"pixels": int(n.sum()), "r_bins": VIGNETTE_BINS,
                "y": rd(np.where(n > 0, s / np.maximum(n, 1), np.nan)), "n": n.tolist(),
                "sector_r_bins": SECTOR_RADIUS_BINS, "sectors": SECTORS,
                "sector_y": rd(np.where(cn > 0, cs / np.maximum(cn, 1), np.nan)
                               .reshape(SECTOR_RADIUS_BINS, SECTORS)),
                "sector_n": cn.reshape(SECTOR_RADIUS_BINS, SECTORS).tolist(),
                "note": "r = distance to the centre / half diagonal; sector k covers angles "
                        "[k * 45 - 180, (k + 1) * 45 - 180) degrees from +x towards +y (down)"}


def measure_pic(pic: Pic, layout: dict, bg_idx) -> tuple[dict, dict]:
    """All targets of one image: (name -> metrics, name -> HaldCLUT node array)."""
    feats, luts = {}, {}
    for feat in layout["features"]:
        res = MEASURES[feat["kind"]](pic, feat, None)
        if "_lut" in res:
            luts[feat["name"]] = res.pop("_lut")
        feats[feat["name"]] = res
    if bg_idx is not None:
        feats["background"] = m_background(pic, bg_idx)
    return feats, luts


# --- ID code -------------------------------------------------------------------------------------

def read_code(arr: np.ndarray, code: dict) -> int | None:
    """Reads the block code; the threshold is the midpoint of the black and the white prefix cell."""
    if list(code["prefix"]) != [1, 0] or not code.get("black_is_one", True):
        raise ValueError("unsupported ID code layout in the manifest")
    cells = []
    for i in range(len(code["prefix"]) + code["bits"]):
        x = code["x"] + i * code["block_w"] + code["block_w"] // 2
        y = code["y"] + code["block_h"] // 2
        r = CODE_CELL_RADIUS
        cells.append(float(arr[y - r:y + r + 1, x - r:x + r + 1].mean(dtype=np.float64)))
    black, white = cells[0], cells[1]
    if white - black < MIN_CODE_CONTRAST:
        return None
    bits = [1 if c < (black + white) / 2 else 0 for c in cells[2:]]
    return int("".join(map(str, bits)), 2)


# --- Worker --------------------------------------------------------------------------------------

_STATE: dict = {}


def _init(manifest: dict, base: Path) -> None:
    _STATE["manifest"], _STATE["base"] = manifest, base
    _STATE["sizes"] = {tuple(v["size"]): k for k, v in manifest["layouts"].items()}
    _STATE["by_index"] = {r["index"]: r for r in manifest["images"]}


def work(path: str) -> dict:
    """Identifies and measures one file. Returns a status dict; never raises."""
    t0 = time.time()
    try:
        manifest, base = _STATE["manifest"], _STATE["base"]
        pic = open_pic(Path(path), _STATE["sizes"])
        if pic is None:
            return {"status": "skip", "path": path}
        layout_name = _STATE["sizes"][tuple(pic.size)]
        layout = manifest["layouts"][layout_name]
        index = read_code(pic.arr, layout["id_code"])
        rec = _STATE["by_index"].get(index)
        if rec is None or rec["layout"] != layout_name:
            return {"status": "skip", "path": path}
        orig_rel = rec["files"][0]["file"]
        orig = open_pic(base / orig_rel, {tuple(layout["size"]): layout_name})
        if orig is None:
            return {"status": "error", "path": path,
                    "message": f"original {orig_rel} of {rec['id']} is missing or has the wrong size"}
        bg_idx = background_mask(orig, layout) if layout_name == "master" else None
        f_in, l_in = measure_pic(orig, layout, bg_idx)
        f_out, l_out = measure_pic(pic, layout, bg_idx)
        return {
            "status": "ok", "path": path, "id": rec["id"], "seconds": time.time() - t0,
            "luts": {"in": l_in, "out": l_out},
            "record": {
                "id": rec["id"], "index": rec["index"], "block": rec["block"],
                "file": str(Path(path).resolve()), "original": orig_rel, "layout": layout_name,
                "edits": rec["edits"], "size": pic.size,
                "profile_in": orig.profile, "profile_out": pic.profile,
                "features": {name: {"in": f_in[name], "out": f_out[name]} for name in f_in},
            },
        }
    except Exception as error:  # one bad image must not stop the run
        return {"status": "error", "path": path, "message": f"{type(error).__name__}: {error}"}


# --- Fit -----------------------------------------------------------------------------------------
# Closed-form models of the global sliders, fitted to wedge64, chart24 and gamut18 only. Errors are
# in 8-bit sRGB code steps of the (unclipped, signed) sRGB encoding of linear light.

CHART_NAMES = ("dark skin", "light skin", "blue sky", "foliage", "blue flower", "bluish green",
               "orange", "purplish blue", "moderate red", "purple", "yellow green",
               "orange yellow", "blue", "green", "red", "yellow", "magenta", "cyan", "white",
               "neutral 8", "neutral 6.5", "neutral 5", "neutral 3.5", "black")
GAMUT_NAMES = tuple(f"{c} {int(s * 100)}" for s in (1.0, 0.75, 0.5)
                    for c in ("red", "green", "blue", "cyan", "magenta", "yellow"))
GREY_STEPS = slice(4, 60, 4)  # wedge64 steps used as grey references for the colour sliders
NEUTRALS = range(18, 24)  # chart24 patches without chroma
SKIN_HUE = (40.0, 60.0)  # Oklch hue band of skin tones, degrees
P3_TO_SRGB64 = np.linalg.inv(_rgb_to_xyz("sRGB")) @ _rgb_to_xyz("Display P3")
SRGB_TO_P3 = np.linalg.inv(P3_TO_SRGB64)
EXPOSURE_STEPS = 50.0  # slider units per EV


def enc8(lin) -> np.ndarray:
    """Signed sRGB encoding of linear light in 8-bit code steps (negatives and > 1 kept)."""
    a = np.asarray(lin, np.float64)
    mag = np.abs(a)
    return 255.0 * np.sign(a) * np.where(mag <= 0.0031308, mag * 12.92, 1.055 * mag ** (1 / 2.4) - 0.055)


def step_err(pred, out) -> tuple[float, float]:
    e = np.abs(enc8(pred) - enc8(out))
    return float(e.max()), float(e.mean())


def clip_p3(lin: np.ndarray) -> np.ndarray:
    """Per-channel clip to the Display P3 container, in and out of linear sRGB primaries."""
    return np.clip(lin @ SRGB_TO_P3.T, 0.0, 1.0) @ P3_TO_SRGB64.T


class Series:
    """The single-slider images of a measurement file, looked up by block, slider and value."""

    def __init__(self, doc: dict):
        self.doc = doc
        self.single: dict[tuple[str, str, int], dict] = {}
        for rec in doc["images"].values():
            if len(rec["edits"]) == 1 and rec["edits"][0].get("kind") == "slider":
                e = rec["edits"][0]
                self.single[(rec["block"], e["code"], e["value"])] = rec

    def values(self, code: str, block: str = "A") -> list[int]:
        return sorted(v for b, c, v in self.single if b == block and c == code)

    def get(self, code: str, value: int, block: str = "A") -> dict:
        return self.single[(block, code, value)]

    @staticmethod
    def grey(rec: dict, side: str) -> np.ndarray:
        return np.array(rec["features"]["wedge64"][side]["y"], np.float64)

    @staticmethod
    def greys_rgb(rec: dict, side: str) -> np.ndarray:
        return np.array(rec["features"]["wedge64"][side]["mean"], np.float64)

    @staticmethod
    def colours(rec: dict, side: str) -> np.ndarray:
        f = rec["features"]
        return np.array(f["chart24"][side]["rgb"] + f["gamut18"][side]["rgb"], np.float64)

    def everything(self, rec: dict, side: str) -> np.ndarray:
        return np.concatenate([self.greys_rgb(rec, side), self.colours(rec, side)])


def usable(code_out: np.ndarray) -> np.ndarray:
    return (code_out > 1.5) & (code_out < 253.5)  # not crushed, not clipped


def lstsq(basis: list[np.ndarray], target: np.ndarray, mask: np.ndarray) -> np.ndarray:
    b = np.stack([c[mask] for c in basis], axis=1)
    return np.linalg.lstsq(b, target[mask], rcond=None)[0]


class Fit:
    """Collects table rows, details for the JSON file and the data of the plots."""

    def __init__(self, doc: dict):
        self.s = Series(doc)
        self.rows: list[dict] = []
        self.detail: dict = {}
        self.plot: dict = {"tone": {}, "colour": {}, "warmth": {}}
        self.k_con = self.b_per_v = None
        self.s_brt: dict[int, float] = {}

    def row(self, label: str, text: str, mx=None, mean=None, **params) -> None:
        self.rows.append({"label": label, "text": text, "max": mx, "mean": mean, "params": params})

    # -- tone sliders, on the wedge64 steps
    def tone_point(self, code: str, v: int, pred: np.ndarray, yi: np.ndarray, yo: np.ndarray):
        self.plot["tone"].setdefault(code, {})[v] = (enc8(yi), enc8(yo), enc8(np.clip(pred, 0, 1)))

    def exposure(self) -> None:
        for v in self.s.values("EXP"):
            rec = self.s.get("EXP", v)
            yi, yo = self.s.grey(rec, "in"), self.s.grey(rec, "out")
            m = (yi > 0.005) & (yo < 0.9)
            ev = float(np.median(np.log2(yo[m] / yi[m])))
            pred = np.clip(yi * 2 ** (v / EXPOSURE_STEPS), 0, 1)
            mx, mean = step_err(pred, yo)
            self.tone_point("EXP", v, pred, yi, yo)
            self.row(f"EXP {v:+d}", f"EV {ev:+.3f}  (model {v / EXPOSURE_STEPS:+.2f})", mx, mean,
                     ev=ev, model_ev=v / EXPOSURE_STEPS)
            pi, po = self.s.everything(rec, "in"), self.s.everything(rec, "out")
            cmx, cmean = step_err(clip_p3(pi * 2 ** (v / EXPOSURE_STEPS)), po)
            self.row(f"EXP {v:+d} colour", "gain, clip to P3", cmx, cmean)

    def black_point(self) -> None:
        ratios = []
        for v in self.s.values("BLK"):
            rec = self.s.get("BLK", v)
            yi, yo = self.s.grey(rec, "in"), self.s.grey(rec, "out")

            def worst(grid):
                p = np.clip((yi[None] - grid[:, None]) / (1 - grid[:, None]), 0, 1)
                return np.abs(enc8(p) - enc8(yo)[None]).max(axis=1)
            coarse = np.arange(-800, 801) * 1e-4
            b0 = coarse[np.argmin(worst(coarse))]
            fine = b0 + np.arange(-100, 101) * 2e-6
            b = float(fine[np.argmin(worst(fine))])
            pred = np.clip((yi - b) / (1 - b), 0, 1)
            mx, mean = step_err(pred, yo)
            self.tone_point("BLK", v, pred, yi, yo)
            ratios.append(b / v)
            self.row(f"BLK {v:+d}", f"b {b:+.4f}  b/v {b / v:.6f}", mx, mean, b=b, b_per_v=b / v)
        if ratios:
            self.b_per_v = float(np.mean(ratios))

    def contrast(self) -> None:
        fits = []
        for v in self.s.values("CON"):
            rec = self.s.get("CON", v)
            yi, yo = self.s.grey(rec, "in"), self.s.grey(rec, "out")
            x, xo = np.sqrt(np.clip(yi, 0, 1)), np.sqrt(np.clip(yo, 0, 1))
            m = usable(enc8(yo)) & (x > 0) & (x < 1)
            shape = x * (1 - x) * (2 * x - 1)
            c = float(lstsq([shape], xo - x, m)[0])
            a, b = lstsq([x * (1 - x), x * x * (1 - x)], xo - x, m)
            pivot = float(-a / b)
            pred = np.clip(x + c * shape, 0, 1) ** 2
            mx, mean = step_err(pred, yo)
            k = c / (v / 100)
            fits.append((v, yi, yo, x, shape, k))
            self.tone_point("CON", v, pred, yi, yo)
            self.row(f"CON {v:+d}", f"k {k:.3f}  pivot x {pivot:.3f} (code {enc8(pivot ** 2):.0f})",
                     mx, mean, c=c, k=k, pivot_x=pivot, pivot_code=float(enc8(pivot ** 2)))
        if fits:
            self.k_con = float(np.mean([f[5] for f in fits]))
            errs = [step_err(np.clip(x + self.k_con * v / 100 * shape, 0, 1) ** 2, yo)
                    for v, _, yo, x, shape, _ in fits]
            self.row("CON common", f"k {self.k_con:.3f}", max(e[0] for e in errs),
                     float(np.mean([e[1] for e in errs])), k=self.k_con)

    def brightness(self) -> None:
        gam = 2.6
        for v in self.s.values("BRT"):
            rec = self.s.get("BRT", v)
            yi, yo = self.s.grey(rec, "in"), self.s.grey(rec, "out")
            if v > 0:
                x, xo = np.clip(yi, 0, 1) ** (1 / gam), np.clip(yo, 0, 1) ** (1 / gam)
                m = usable(enc8(yo)) & (x > 0) & (x < 1)
                shape = x * (1 - x) * (1 + gam * x)
                s = float(lstsq([shape], xo - x, m)[0])
                pred = np.clip(x + s * shape, 0, 1) ** gam
                mx, mean = step_err(pred, yo)
                self.s_brt[v] = s
                self.tone_point("BRT", v, pred, yi, yo)
                self.row(f"BRT {v:+d}", f"s {s:.4f}  s/(v/100) {s / (v / 100):.3f}", mx, mean,
                         s=s, gamma=gam)
            else:
                best = None
                for g in np.round(np.arange(1.0, 3.61, 0.1), 1):
                    x, xo = np.clip(yi, 0, 1) ** (1 / g), np.clip(yo, 0, 1) ** (1 / g)
                    m = usable(enc8(yo)) & (x > 0) & (x < 1)
                    a, b = lstsq([x * (1 - x), x * x * (1 - x)], xo - x, m)
                    pred = np.clip(x + x * (1 - x) * (a + b * x), 0, 1) ** g
                    mx, mean = step_err(pred, yo)
                    if best is None or mx < best[0]:
                        best = (mx, mean, float(g), float(a), float(b), pred)
                mx, mean, g, a, b, pred = best
                self.tone_point("BRT", v, pred, yi, yo)
                self.row(f"BRT {v:+d}", f"cubic g {g:.1f}  a {a:+.3f}  b {b:+.3f}", mx, mean,
                         gamma=g, a=a, b=b)
        neg = [r["params"] for r in self.rows if r["label"] in ("BRT -50", "BRT -100")]
        if len(neg) == 2:
            shape = [p["b"] / p["a"] for p in neg]
            same = (abs(neg[0]["gamma"] - neg[1]["gamma"]) < 0.3
                    and abs(shape[0] - shape[1]) < 0.2 * abs(shape[0]))
            self.row("BRT negative", "common form" if same else "no common form",
                     verdict="common form" if same else "no common form")

    # -- colour sliders
    def saturation_negative(self) -> None:
        for v in (x for x in self.s.values("SAT") if x < 0):
            rec = self.s.get("SAT", v)
            xi = np.concatenate([self.s.colours(rec, "in"), self.s.greys_rgb(rec, "in")[::8]])
            xo = np.concatenate([self.s.colours(rec, "out"), self.s.greys_rgb(rec, "out")[::8]])
            ok = (xo.max(1) < 0.995) & (xo.min(1) > 0.002)
            m = xi.mean(1, keepdims=True)  # equal weights in linear light, not luminance
            d, t = (xi - m)[ok], (xo - m)[ok]
            s_free = float((d * t).sum() / (d * d).sum())
            for tag, s in (("check", 1 + v / 100), ("free", s_free)):
                s = 0.0 if abs(s) < 5e-4 else s  # no "-0.000" in the table
                mx, mean = step_err((m + s * (xi - m))[ok], xo[ok])
                self.row(f"SAT {v:+d} {tag}", f"s {s:.3f}", mx, mean, s=s)

    def per_patch_factor(self, code: str, v: int) -> None:
        rec = self.s.get(code, v)
        xi, xo = self.s.colours(rec, "in"), self.s.colours(rec, "out")
        g = xi.mean(1, keepdims=True)
        d, t = xi - g, xo - g
        s = (d * t).sum(1) / np.maximum((d * d).sum(1), 1e-12)
        res = np.abs(enc8(g + s[:, None] * d) - enc8(xo)).max(1)
        li, lo = oklch(oklab(xi)), oklch(oklab(xo))
        sel = li[:, 1] > 0.02
        sat = (xi.max(1) - xi.min(1)) / np.maximum(xi.max(1), 1e-9)
        names = list(CHART_NAMES) + list(GAMUT_NAMES)
        ratio = float(np.median(lo[sel, 1] / li[sel, 1]))
        self.detail.setdefault("per_patch_factor", {})[f"{code}{v:+d}"] = {
            "chroma_ratio_median": rd(ratio), "grey_mean_ratio_min": rd((xo.mean(1) / xi.mean(1)).min()),
            "grey_mean_ratio_max": rd((xo.mean(1) / xi.mean(1)).max()),
            "patches": [{"name": names[i], "sat_hsv": rd(sat[i]), "hue": rd(li[i, 2], 2),
                         "chroma": rd(li[i, 1]), "s": rd(s[i], 4), "residual": rd(res[i], 3),
                         "skin": bool(SKIN_HUE[0] <= li[i, 2] <= SKIN_HUE[1])}
                        for i in np.nonzero(sel)[0]]}
        self.plot["colour"].setdefault(code, {})[v] = (sat[sel], s[sel], li[sel, 2], [names[i] for i in np.nonzero(sel)[0]])
        self.row(f"{code} {v:+d}", f"s_i med {np.median(s[sel]):.2f} [{s[sel].min():.2f}..{s[sel].max():.2f}]"
                 f"  res med {np.median(res[sel]):.1f}", float(res[sel].max()), float(res[sel].mean()),
                 s_median=float(np.median(s[sel])), residual_median=float(np.median(res[sel])),
                 chroma_ratio_median=ratio)

    def colour_sliders(self) -> None:
        self.saturation_negative()
        for v in (x for x in self.s.values("SAT") if x > 0):
            self.per_patch_factor("SAT", v)
        for v in self.s.values("VIB"):
            self.per_patch_factor("VIB", v)
        pf = self.detail.get("per_patch_factor", {})
        if "VIB+50" in pf and "VIB+100" in pf:
            a, b = pf["VIB+50"]["chroma_ratio_median"], pf["VIB+100"]["chroma_ratio_median"]
            self.row("VIB +50 vs +100", f"median C ratio {a:.3f} vs {b:.3f}", chroma_ratio_50=a,
                     chroma_ratio_100=b)

    def warmth_tint(self) -> None:
        names = list(CHART_NAMES) + list(GAMUT_NAMES) + [f"grey {i}" for i in range(64)[GREY_STEPS]]
        neutral = np.array([i in NEUTRALS or n.startswith("grey") for i, n in enumerate(names)])
        for code in ("WRM", "TNT"):
            for v in self.s.values(code):
                rec = self.s.get(code, v)
                xi = np.concatenate([self.s.colours(rec, "in"), self.s.greys_rgb(rec, "in")[GREY_STEPS]])
                xo = np.concatenate([self.s.colours(rec, "out"), self.s.greys_rgb(rec, "out")[GREY_STEPS]])
                ok = (xo.max(1) < 0.99) & (xo.min(1) > 0.003) & (xi.max(1) < 0.99)
                gains = (xi[ok] * xo[ok]).sum(0) / (xi[ok] ** 2).sum(0)
                mx, mean = step_err((xi * gains)[ok], xo[ok])
                li, lo = oklab(xi), oklab(xo)
                dab = (lo - li)[:, 1:]
                grey = dab[-14:] if len(dab) >= 14 else dab[:0]
                shift = float(np.abs(grey).max()) if len(grey) else 0.0
                self.detail.setdefault("warmth_tint", {})[f"{code}{v:+d}"] = {
                    "gains": rd(gains / gains[1]), "grey_shift_max": rd(shift),
                    "patches": [{"name": names[i], "da": rd(dab[i, 0]), "db": rd(dab[i, 1]),
                                 "neutral": bool(neutral[i])} for i in range(len(names))]}
                self.plot["warmth"].setdefault(code, {})[v] = (dab, neutral)
                self.row(f"{code} {v:+d} diag", f"gains R/G {gains[0] / gains[1]:.3f} B/G "
                         f"{gains[2] / gains[1]:.3f}", mx, mean, gains=rd(gains / gains[1]))
                self.row(f"{code} {v:+d} grey", f"Oklab shift max {shift * 1000:.1f}e-3", None, None,
                         grey_shift=shift)

    # -- order of operations and colour space
    def order(self) -> None:
        s = self.s
        recs = {r["id"]: r for r in s.doc["images"].values() if r["block"] == "B"}
        if "B01" in recs and "B02" in recs:
            mx, mean = step_err(s.everything(recs["B02"], "out"), s.everything(recs["B01"], "out"))
            self.row("B01 vs B02", "set order reversed", mx, mean)
        if None in (self.k_con, self.b_per_v) or 50 not in self.s_brt:
            return
        models = {
            "EXP": lambda y, v: np.clip(y * 2 ** (v / EXPOSURE_STEPS), 0, None),
            "BLK": lambda y, v: np.clip((y - self.b_per_v * v) / (1 - self.b_per_v * v), 0, None),
            "CON": lambda y, v: self.con(np.clip(y, 0, 1), v),
            "BRT": lambda y, v: self.brt(np.clip(y, 0, 1), self.s_brt[50]),
        }
        done = set()
        for cid in sorted(recs):
            r = recs[cid]
            codes = [e["code"] for e in r["edits"]]
            key = frozenset(codes)
            if key in done or not all(c in models for c in codes) or len(codes) != 2:
                continue
            done.add(key)
            yi, yo = s.grey(r, "in"), s.grey(r, "out")
            vals = {e["code"]: e["value"] for e in r["edits"]}
            for seq in (codes, codes[::-1]):
                y = yi
                for c in seq:
                    y = models[c](y, vals[c])
                mx, mean = step_err(np.clip(y, 0, 1), yo)
                self.row(f"{cid} {'>'.join(seq)}", "model chain", mx, mean, order=seq)

    def con(self, y: np.ndarray, v: float) -> np.ndarray:
        x = np.sqrt(y)
        return np.clip(x + self.k_con * v / 100 * x * (1 - x) * (2 * x - 1), 0, 1) ** 2

    @staticmethod
    def brt(y: np.ndarray, s: float, gam: float = 2.6) -> np.ndarray:
        x = y ** (1 / gam)
        return np.clip(x + s * x * (1 - x) * (1 + gam * x), 0, 1) ** gam

    def colour_space(self) -> None:
        s = self.s
        for v in s.values("EXP", "C"):
            c = s.get("EXP", v, "C")
            mx, mean = step_err(clip_p3(s.everything(c, "in") * 2 ** (v / EXPOSURE_STEPS)),
                                s.everything(c, "out"))
            self.row(f"{c['id']} EXP {v:+d} P3", "gain, clip to P3", mx, mean)
            if ("A", "EXP", v) in s.single:
                a = s.get("EXP", v)
                mx, mean = step_err(clip_p3(s.everything(a, "in") * 2 ** (v / EXPOSURE_STEPS)),
                                    s.everything(a, "out"))
                self.row(f"{a['id']} EXP {v:+d} P3", "gain, clip to P3", mx, mean)
        for code in sorted({c for b, c, _ in s.single if b == "C"}):
            for v in s.values(code, "C"):
                if ("A", code, v) not in s.single:
                    continue
                c, a = s.get(code, v, "C"), s.get(code, v)
                p3_codes = enc8(s.everything(c, "out") @ SRGB_TO_P3.T)
                mx, mean = step_err_codes(p3_codes, enc8(s.everything(a, "out")))
                self.row(f"{c['id']} vs {a['id']}", "P3 codes vs sRGB codes", mx, mean)


def step_err_codes(a: np.ndarray, b: np.ndarray) -> tuple[float, float]:
    e = np.abs(a - b)
    return float(e.max()), float(e.mean())


def run_fit(doc: dict) -> Fit:
    fit = Fit(doc)
    for step in (fit.exposure, fit.black_point, fit.contrast, fit.brightness, fit.colour_sliders,
                 fit.warmth_tint, fit.order, fit.colour_space):
        step()
    return fit


def format_table(rows: list[dict]) -> str:
    def cell(v):
        return "     -" if v is None else f"{v:6.2f}"
    w1 = max(len(r["label"]) for r in rows)
    w2 = max(len(r["text"]) for r in rows)
    out = []
    for r in rows:
        err = "" if r["max"] is None else f"  max {cell(r['max'])}  mean {cell(r['mean'])}"
        out.append(f"{r['label']:<{w1}}  {r['text']:<{w2}}{err}".rstrip())
    return "\n".join(out)


def make_plots(fit: Fit, outdir: Path) -> list[Path]:
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    dark = "#222222"
    plt.rcParams.update({
        "figure.facecolor": "white", "axes.facecolor": "white", "savefig.facecolor": "white",
        "text.color": dark, "axes.edgecolor": dark, "axes.labelcolor": dark, "xtick.color": dark,
        "ytick.color": dark, "font.size": 8, "axes.grid": True, "grid.color": "#dddddd",
        "legend.frameon": False})
    palette = ["#1b6ca8", "#c0392b", "#2e8b57", "#8e44ad"]
    outdir.mkdir(parents=True, exist_ok=True)
    paths = []

    def empty(ax):
        ax.text(0.5, 0.5, "no data", ha="center", va="center", transform=ax.transAxes)

    fig, axes = plt.subplots(2, 2, figsize=(8, 7), dpi=100)
    titles = {"EXP": "Exposure", "BLK": "Black point", "CON": "Contrast", "BRT": "Brightness"}
    for ax, code in zip(axes.flat, titles):
        ax.set_title(f"{titles[code]} ({code})")
        ax.plot([0, 255], [0, 255], color="#999999", lw=0.8, ls="--")
        for col, (v, (ei, eo, ep)) in zip(palette, sorted(fit.plot["tone"].get(code, {}).items())):
            row = next(r for r in fit.rows if r["label"] == f"{code} {v:+d}")
            ax.scatter(ei, eo, s=7, color=col, label=f"{v:+d} (max {row['max']:.1f})")
            ax.plot(ei, ep, color=dark, lw=0.9)
        if code not in fit.plot["tone"]:
            empty(ax)
        else:
            ax.legend(loc="upper left", fontsize=7, title="dots measured, line model", title_fontsize=7)
        ax.set_xlim(0, 255)
        ax.set_ylim(0, 255)
        ax.set_xlabel("input code")
        ax.set_ylabel("output code")
    fig.tight_layout()
    paths.append(outdir / "tone.png")
    fig.savefig(paths[-1])
    plt.close(fig)

    fig, axes = plt.subplots(1, 2, figsize=(8, 3.8), dpi=100)
    for ax, code, title in zip(axes, ("SAT", "VIB"), ("Saturation", "Vibrance")):
        ax.set_title(f"{title} ({code}): factor per patch")
        for v, (sat, s, hue, names) in sorted(fit.plot["colour"].get(code, {}).items()):
            # the same colour for the same slider value in both panels
            col = palette[(-100, -50, 50, 100).index(v) % len(palette)] if v in (-100, -50, 50, 100) else dark
            skin = (hue >= SKIN_HUE[0]) & (hue <= SKIN_HUE[1])
            ax.scatter(sat[~skin], s[~skin], s=14, color=col, label=f"{v:+d}")
            ax.scatter(sat[skin], s[skin], s=34, facecolor="none", edgecolor=col, lw=1.4)
        if code not in fit.plot["colour"]:
            empty(ax)
        else:
            ax.scatter([], [], s=34, facecolor="none", edgecolor=dark, label="skin hue (ring)")
            ax.legend(fontsize=7)
        ax.set_xlabel("saturation of the input (linear HSV)")
        ax.set_ylabel("factor s_i")
    fig.tight_layout()
    paths.append(outdir / "colour.png")
    fig.savefig(paths[-1])
    plt.close(fig)

    fig, axes = plt.subplots(1, 2, figsize=(8, 3.8), dpi=100)
    for ax, code, title in zip(axes, ("WRM", "TNT"), ("Warmth", "Tint")):
        ax.set_title(f"{title} ({code}): Oklab shift per patch")
        data = fit.plot["warmth"].get(code, {})
        for col, v in zip(("#c0392b", "#1b6ca8"), (100, -100)):
            if v in data:
                dab, neutral = data[v]
                ax.scatter(dab[~neutral, 0] * 1000, dab[~neutral, 1] * 1000, s=14, color=col,
                           label=f"{v:+d}")
                ax.scatter(dab[neutral, 0] * 1000, dab[neutral, 1] * 1000, s=26, marker="x",
                           color=dark, label="neutral" if v == 100 else None)
        if not data:
            empty(ax)
        else:
            ax.legend(fontsize=7)
        ax.axhline(0, color="#999999", lw=0.8)
        ax.axvline(0, color="#999999", lw=0.8)
        ax.set_xlabel("delta a (x 1000)")
        ax.set_ylabel("delta b (x 1000)")
    fig.tight_layout()
    paths.append(outdir / "warmth.png")
    fig.savefig(paths[-1])
    plt.close(fig)
    return paths


def fit_command(source: Path, out: Path | None, plots: Path | None) -> int:
    try:
        doc = json.loads(source.read_text(encoding="utf-8"))
        if doc.get("schema_version") != SCHEMA_VERSION:
            raise ValueError(f"{source} is not a messwerte.json of schema version {SCHEMA_VERSION}")
        print(f"Fitting {len(doc['images'])} images", file=sys.stderr)
        fit = run_fit(doc)
    except (OSError, ValueError, KeyError) as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1
    if not fit.rows:
        print(f"{PROG}: error: no single-slider images found in {source}", file=sys.stderr)
        return 1
    print("Errors in 8-bit sRGB code steps; EXP, BLK, CON, BRT on the wedge64 steps, colour "
          "models on chart24 and gamut18")
    print(format_table(fit.rows))
    try:
        if out is not None:
            out.parent.mkdir(parents=True, exist_ok=True)
            doc_out = {"schema_version": SCHEMA_VERSION, "tool": PROG, "units": "8-bit sRGB code steps",
                       "rows": [{**r, "max": rd(r["max"], 3) if r["max"] is not None else None,
                                 "mean": rd(r["mean"], 3) if r["mean"] is not None else None,
                                 "params": json.loads(json.dumps(r["params"], default=float))}
                                for r in fit.rows], "details": fit.detail}
            out.write_text(json.dumps(doc_out, ensure_ascii=False, allow_nan=False, indent=1) + "\n",
                           encoding="utf-8")
            print(f"Wrote {out}", file=sys.stderr)
        if plots is not None:
            for p in make_plots(fit, plots):
                print(f"Wrote {p}", file=sys.stderr)
    except OSError as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1
    return 0


# --- Command line --------------------------------------------------------------------------------

def collect(paths: list[Path]) -> list[Path]:
    found: list[Path] = []
    for p in paths:
        if p.is_dir():
            found += [f for f in sorted(p.rglob("*")) if f.is_file() and f.suffix.lower() in SUFFIXES]
        elif p.suffix.lower() in SUFFIXES:
            found.append(p)
    seen: set[Path] = set()
    return [f for f in found if not (f.resolve() in seen or seen.add(f.resolve()))]


def usage_error(message: str) -> int:
    print(f"{PROG}: error: {message}", file=sys.stderr)
    print(f"Try '{PROG} --help'.", file=sys.stderr)
    return 2


def parse(argv: list[str]) -> tuple[Path, Path, int, list[Path]]:
    manifest = out = None
    jobs = os.cpu_count() or 1
    paths: list[Path] = []
    args = list(argv)
    while args:
        a = args.pop(0)
        if a in ("--manifest", "--out", "--jobs"):
            if not args:
                raise ValueError(f"{a} needs a value")
            value = args.pop(0)
            if a == "--manifest":
                manifest = Path(value).expanduser()
            elif a == "--out":
                out = Path(value).expanduser()
            else:
                if not value.isdigit() or int(value) < 1:
                    raise ValueError("--jobs takes a whole number of at least 1")
                jobs = int(value)
        elif a.startswith("-") and a != "-":
            raise ValueError(f"unknown option '{a}'")
        else:
            paths.append(Path(a).expanduser())
    if manifest is None:
        raise ValueError("--manifest is required")
    if out is None:
        raise ValueError("--out is required")
    if not paths:
        raise ValueError("at least one RESULT_PATH is required")
    return manifest, out, jobs, paths


def measure(manifest_path: Path, out: Path, jobs: int, paths: list[Path]) -> int:
    for p in paths:
        if not p.exists():
            print(f"{PROG}: error: {p} does not exist", file=sys.stderr)
            return 1
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        files = collect(paths)
        (out / "lut").mkdir(parents=True, exist_ok=True)
    except (OSError, ValueError) as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1
    base = manifest_path.resolve().parent
    start = time.time()
    results: list[dict] = []
    jobs = max(1, min(jobs, len(files)))
    print(f"Measuring {len(files)} files with {jobs} workers", file=sys.stderr)

    def note(res: dict, done: int) -> None:
        if res["status"] == "skip":
            print(f"skipped: {res['path']}", file=sys.stderr)
        elif res["status"] == "error":
            print(f"{PROG}: error: {res['path']}: {res['message']}", file=sys.stderr)
        else:
            print(f"[{done}/{len(files)}] {res['id']}  {res['seconds']:.1f} s  "
                  f"{Path(res['path']).name}", file=sys.stderr)

    if jobs == 1:
        _init(manifest, base)
        for i, f in enumerate(files, 1):
            results.append(work(str(f)))
            note(results[-1], i)
    else:
        ctx = mp.get_context("fork")
        with cf.ProcessPoolExecutor(jobs, mp_context=ctx, initializer=_init,
                                    initargs=(manifest, base)) as pool:
            for i, fut in enumerate(cf.as_completed([pool.submit(work, str(f)) for f in files]), 1):
                results.append(fut.result())
                note(results[-1], i)

    images: dict[str, dict] = {}
    duplicates: list[dict] = []
    for res in sorted((r for r in results if r["status"] == "ok"), key=lambda r: r["path"]):
        if res["id"] in images:
            duplicates.append({"id": res["id"], "file": str(Path(res["path"]).resolve())})
            print(f"{PROG}: warning: ID {res['id']} appears twice, ignoring {res['path']}",
                  file=sys.stderr)
            continue
        images[res["id"]] = res["record"]
        for side, luts in res["luts"].items():
            for arr in luts.values():
                np.save(out / "lut" / f"{res['id']}_{side}.npy", arr)
    ordered = sorted(images.values(), key=lambda r: r["index"])
    expected = [r["id"] for r in manifest["images"]]
    missing = [i for i in expected if i not in images]
    doc = {"schema_version": SCHEMA_VERSION, "tool": PROG,
           "colour": "linear sRGB (D65); Display P3 converted without clipping; y = luminance",
           "images": {r["id"]: r for r in ordered}, "missing": missing, "duplicates": duplicates}
    (out / "messwerte.json").write_text(json.dumps(doc, ensure_ascii=False, allow_nan=False,
                                                   separators=(",", ":")) + "\n", encoding="utf-8")

    blocks = sorted({r["block"] for r in manifest["images"]})
    for b in blocks:
        want = sum(1 for r in manifest["images"] if r["block"] == b)
        got = sum(1 for r in ordered if r["block"] == b)
        print(f"Block {b}  {got:>3} of {want:<3} measured")
    skipped = sum(r["status"] == "skip" for r in results)
    failed = sum(r["status"] == "error" for r in results)
    minutes = (time.time() - start) / 60
    print(f"Total    {len(ordered):>3} of {len(expected):<3} measured, {len(missing)} missing, "
          f"{skipped} skipped, {failed} failed, {minutes:.1f} min")
    if missing:
        print("Missing: " + ", ".join(missing))
    print(f"Wrote {out / 'messwerte.json'} and {len(list((out / 'lut').glob('*.npy')))} LUT files")
    return 1 if failed else 0


def parse_fit(argv: list[str]) -> tuple[Path, Path | None, Path | None]:
    source = out = plots = None
    args = list(argv)
    while args:
        a = args.pop(0)
        if a in ("--out", "--plots"):
            if not args:
                raise ValueError(f"{a} needs a value")
            value = Path(args.pop(0)).expanduser()
            if a == "--out":
                out = value
            else:
                plots = value
        elif a.startswith("-") and a != "-":
            raise ValueError(f"unknown option '{a}'")
        elif source is None:
            source = Path(a).expanduser()
        else:
            raise ValueError("only one MESSWERTE_JSON is allowed")
    if source is None:
        raise ValueError("MESSWERTE_JSON is required")
    return source, out, plots


def main(argv: list[str]) -> int:
    if any(a in ("-h", "--help") for a in argv):
        print(HELP + (HELP_ALL if "all" in argv else ""), end="")
        return 0
    if not argv or argv[0] not in ("measure", "fit"):
        return usage_error("the first argument must be the command 'measure' or 'fit'" if argv
                           else "a command is required")
    try:
        if argv[0] == "fit":
            return fit_command(*parse_fit(argv[1:]))
        manifest, out, jobs, paths = parse(argv[1:])
    except ValueError as error:
        return usage_error(str(error))
    return measure(manifest, out, jobs, paths)


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except BrokenPipeError:
        sys.exit(0)
    except KeyboardInterrupt:
        sys.exit(130)
