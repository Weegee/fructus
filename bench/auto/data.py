# SPDX-License-Identifier: GPL-3.0-or-later
"""The iPhone pairs of the Auto measurement series: originals, iOS results and what is known about each.

The data lives outside the repository (for example ~/Bilder/fructus-auto-1): `manifest.json` from autoimages.py,
`results/pairs.json` (result file to manifest id) and the results under `results/auto/` and `results/hand/`.
"""

from __future__ import annotations

import json
import struct
from dataclasses import dataclass
from pathlib import Path

import numpy as np
from PIL import Image, ImageOps

from measurements.analysis import SRGB_LUT

EXPOSURE_BIAS_TAG = 0x9204
EXIF_IFD = 0x8769


@dataclass(frozen=True)
class Pair:
    id: str
    group: str
    split: str  # "train" or "test"
    hand_edit: dict | None  # for example {"slider": "Belichtung", "value": -50}
    original: Path
    result: Path
    primaries: str  # "srgb" or "p3", of the original
    exposure_bias_ev: float
    gain_map: bool
    origin: str = ""  # "own" or "free" in a series of local pictures


class Pairs(list):
    """A list of Pair; `skipped` maps the manifest id of every pair left out to the reason."""

    def __init__(self):
        super().__init__()
        self.skipped: dict[str, str] = {}


def profile_text(icc: bytes | None) -> str:
    """The description of an ICC profile as plain text ("" without a profile)."""
    if not icc:
        return ""
    text = b""
    try:
        count = struct.unpack(">I", icc[128:132])[0]
        for i in range(count):
            sig, off, size = struct.unpack(">4sII", icc[132 + 12 * i:144 + 12 * i])
            if sig == b"desc":
                text = icc[off:off + size]
                break
    except struct.error:
        text = icc[:512]
    if text[:4] == b"desc" and len(text) >= 12:  # ICC v2: an ASCII string of `count` bytes follows
        body = text[12:12 + struct.unpack(">I", text[8:12])[0]]
    else:  # ICC v4 "mluc": UTF-16BE records; dropping the zero bytes leaves ASCII names readable
        body = text[28:] if text[:4] == b"mluc" else text
    return "".join(ch for ch in body.replace(b"\0", b"").decode("latin-1") if ch.isprintable()).strip()


def primaries_of(description: str) -> str | None:
    """"srgb" or "p3" for the working spaces fructus knows, None for others (Adobe RGB, ProPhoto)."""
    d = description.lower()
    if "p3" in d:
        return "p3"
    if not d or "srgb" in d or d == "c2" or "iec61966" in d:
        return "srgb"
    return None


def exposure_bias(im: Image.Image) -> float:
    """The exposure compensation the photographer set (EXIF ExposureBiasValue) in EV, 0 without it."""
    try:
        value = im.getexif().get_ifd(EXIF_IFD).get(EXPOSURE_BIAS_TAG)
        return float(value) if value is not None else 0.0
    except (TypeError, ValueError, ZeroDivisionError):
        return 0.0


def load_pairs(data: Path) -> Pairs:
    """Every pair with an original and a result; pairs in other primaries are left out and listed in `skipped`."""
    manifest = json.loads((data / "manifest.json").read_text(encoding="utf-8"))
    by_id = {rec["id"]: rec for rec in manifest["images"]}
    results = json.loads((data / "results" / "pairs.json").read_text(encoding="utf-8"))
    pairs = Pairs()
    for name, res in sorted(results.items(), key=lambda kv: kv[1]["id"]):
        rec = by_id.get(res["id"])
        if rec is None:
            pairs.skipped[res["id"]] = "not in manifest.json"
            continue
        original = data / rec["file"]
        result = data / "results" / res.get("kind", "auto") / name
        if not original.is_file() or not result.is_file():
            pairs.skipped[rec["id"]] = "original or result missing"
            continue
        with Image.open(original) as im:
            icc = im.info.get("icc_profile")
            description = profile_text(icc) if icc else rec.get("icc", "")
            bias = exposure_bias(im)
        primaries = primaries_of(description)
        if primaries is None:
            pairs.skipped[rec["id"]] = f"profile {description!r} is no working space of fructus"
            continue
        pairs.append(Pair(rec["id"], rec.get("group", ""), rec.get("split", ""), rec.get("hand_edit"), original, result,
                          primaries, bias, bool(rec.get("gain_map", False)), rec.get("origin", "")))
    return pairs


def load_rgba(path: Path) -> tuple[np.ndarray, str | None]:
    """The upright 8-bit RGBA codes of an image, as the renderer takes them, and its primaries."""
    with Image.open(path) as im:
        primaries = primaries_of(profile_text(im.info.get("icc_profile")))
        upright = ImageOps.exif_transpose(im).convert("RGBA")
        return np.asarray(upright, np.uint8).copy(), primaries


def downscale(lin: np.ndarray, long_edge: int) -> np.ndarray:
    """Block average of a linear image (h, w, c) to `long_edge` pixels on the long side (never enlarged).

    The blocks are those of the analysis image (an_accum.frag): output texel a covers the source texels from
    a * size // out to (a + 1) * size // out, so a result read here and the measure image line up exactly."""
    h, w = lin.shape[:2]
    scale = min(1.0, long_edge / max(w, h))
    ow, oh = max(1, round(w * scale)), max(1, round(h * scale))
    if (ow, oh) == (w, h):
        return lin.astype(np.float32)
    total = np.zeros((h + 1, w + 1, lin.shape[2]), np.float64)
    total[1:, 1:] = np.asarray(lin, np.float64).cumsum(0).cumsum(1)
    ys, xs = np.arange(oh + 1) * h // oh, np.arange(ow + 1) * w // ow
    y0, y1, x0, x1 = ys[:-1, None], ys[1:, None], xs[None, :-1], xs[None, 1:]
    sums = total[y1, x1] - total[y0, x1] - total[y1, x0] + total[y0, x0]
    return (sums / ((y1 - y0) * (x1 - x0))[..., None]).astype(np.float32)


def load_linear(path: Path, long_edge: int = 512) -> tuple[np.ndarray, str | None]:
    """The upright image in linear light of its own primaries, area-averaged to `long_edge`, and those primaries."""
    rgba, primaries = load_rgba(path)
    return downscale(SRGB_LUT[rgba[..., :3]], long_edge), primaries
