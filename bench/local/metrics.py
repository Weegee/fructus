# SPDX-License-Identifier: GPL-3.0-or-later
"""Metrics of the A/B benchmark (PLAN 9.6), computed on the synthetic test image of the measurement series.

The target measurements (edges, ramps, star, noise, patches) are those of bench/measurements/analysis.py, so
a candidate and the phone result are judged by the same code. Images are 8-bit sRGB arrays (height, width, 3).
"""

from __future__ import annotations

import numpy as np

from measurements import analysis as aw

LUMA = np.array([0.2126, 0.7152, 0.0722], np.float32)
TOP_STRIP = 240  # rows above this hold the ID code and the label; they are left out
# Thresholds of the acceptance tests T-ART-1 and T-ART-2 (docs/development/measurements-results.md)
MIN_CODES = 224
MAX_STEP = 4
MAX_OVERSHOOT = 2.0
MAX_OVERSHOOT_SHADOWS_PLUS = 5.0
MAX_HALO_WIDTH = 30.0
HALO_FLOOR_PCT = 1.0  # the halo ends where the deviation falls below this share of the edge contrast
STAR_RADII = (20, 40, 80)


def luma(rgb: np.ndarray) -> np.ndarray:
    return rgb.astype(np.float32) @ LUMA


def encode_srgb(lin: np.ndarray) -> np.ndarray:
    """Linear light (any shape, float) to 8-bit sRGB codes, clipped."""
    lin = np.clip(lin, 0.0, 1.0)
    enc = np.where(lin <= 0.0031308, lin * 12.92, 1.055 * np.power(lin, 1 / 2.4) - 0.055)
    return np.rint(enc * 255).astype(np.uint8)


def phone_to_srgb(path) -> np.ndarray | None:
    """Reads a result of the phone (Display P3 or sRGB) as 8-bit sRGB codes; colours outside sRGB are clipped."""
    pic = aw.open_pic(path)
    return None if pic is None else encode_srgb(pic.lin(pic.arr))


def measure(rgb: np.ndarray, layout: dict) -> dict:
    """All targets of the test image, as bench/measurements/analysis.py measures them."""
    return aw.measure_pic(aw.Pic(rgb, "sRGB"), layout, None)[0]


def rect(layout: dict, name: str) -> tuple[int, int, int, int]:
    return next(tuple(f["rect"]) for f in layout["features"] if f["name"] == name)


def crop(img: np.ndarray, r: tuple[int, int, int, int], margin: int = 0) -> np.ndarray:
    x, y, w, h = r
    return img[y + margin:y + h - margin, x + margin:x + w - margin]


CALIBRATION_RECTS = ("wedge21", "wedge64", "chart24", "gamut18", "dark_region", "bright_region")
DETAIL_RECTS = ("hard_edge", "slanted_edge", "siemens_star", "lines_dark_on_light", "lines_light_on_dark")


def mean_change(out: np.ndarray, src: np.ndarray, layout: dict) -> float:
    """Mean change of the luminance code over the flat targets (the calibration region of Shadows, Brilliance)."""
    return float(np.mean([luma(crop(out, rect(layout, n))).mean() - luma(crop(src, rect(layout, n))).mean()
                          for n in CALIBRATION_RECTS]))


def detail_change(out: np.ndarray, src: np.ndarray, layout: dict) -> float:
    """Mean absolute change of the luminance code over edges, star and lines (the calibration region of Definition)."""
    return float(np.mean([np.abs(luma(crop(out, rect(layout, n))) - luma(crop(src, rect(layout, n)))).mean()
                          for n in DETAIL_RECTS]))


def noise_std(rgb: np.ndarray, layout: dict, name: str = "noise_luma4") -> float:
    return float(luma(crop(rgb, rect(layout, name), 10)).std())


def noise_ratio(out: np.ndarray, src: np.ndarray, layout: dict, name: str) -> float:
    return noise_std(out, layout, name) / max(noise_std(src, layout, name), 1e-9)


def chroma_ratio(out: np.ndarray, src: np.ndarray, layout: dict, name: str = "noise_rgb8") -> float:
    def chroma_std(img: np.ndarray) -> float:
        c = crop(img, rect(layout, name), 10).astype(np.float32)
        y = c @ LUMA
        return float(np.hypot((c[..., 0] - y).std(), (c[..., 2] - y).std()))
    return chroma_std(out) / max(chroma_std(src), 1e-9)


def edge_halo(edge: dict) -> dict:
    """Overshoot and undershoot (% of the edge contrast) and the width of the halo of an edge measurement.

    Width: the farthest distance from the edge, within the 70 px of the measurement, at which the deviation
    from the plateau is still at least HALO_FLOOR_PCT of the edge contrast.
    """
    esf = np.array([np.nan if v is None else v for v in edge["esf"]], np.float64)
    pos = edge["pos0"] + edge["dpos"] * np.arange(len(esf))
    step = edge["step"]
    if step is None or not step > 1e-6:
        return {"over_pct": None, "under_pct": None, "width_px": None}
    floor = HALO_FLOOR_PCT / 100 * step
    near = np.abs(pos) < aw.NEAR
    over = np.nan_to_num(esf - edge["high"], nan=-1.0)
    under = np.nan_to_num(edge["low"] - esf, nan=-1.0)
    hit = near & (((pos >= 0) & (over >= floor)) | ((pos < 0) & (under >= floor)))
    width = float(np.max(np.abs(pos[hit]))) if hit.any() else 0.0
    return {"over_pct": edge["overshoot_pct"], "under_pct": edge["undershoot_pct"], "width_px": width}


def hue_error(feat_out: dict, feat_in: dict) -> dict:
    """Hue change in Oklab (degrees) over the colour patches of the chart and the gamut, input against output."""
    errors = []
    for name in ("chart24", "gamut18"):
        lch_in = np.array(feat_in[name]["lch"], np.float64)
        lch_out = np.array(feat_out[name]["lch"], np.float64)
        keep = (lch_in[:, 1] > 0.03) & (lch_out[:, 1] > 0.01)
        diff = (lch_out[keep, 2] - lch_in[keep, 2] + 180) % 360 - 180
        errors += list(np.abs(diff))
    return {"mean_deg": float(np.mean(errors)), "max_deg": float(np.max(errors))}


def clipped_share(out: np.ndarray, src: np.ndarray) -> float:
    """Share of pixels (below the top strip) that are newly at code 0 or 255 in a channel."""
    o, s = out[TOP_STRIP:], src[TOP_STRIP:]
    new = ((o == 255) & (s != 255)) | ((o == 0) & (s != 0))
    return float(new.any(axis=-1).mean())


def colour_lost(out: np.ndarray, src: np.ndarray, min_chroma: int = 40, keep: float = 0.3) -> float:
    """Share of the colourful pixels of the input (max - min of the codes above `min_chroma`) whose chroma is
    below `keep` of the input's afterwards: colours that ran to white, grey or black."""
    o, s = out[TOP_STRIP:].astype(np.int16), src[TOP_STRIP:].astype(np.int16)
    chroma_in, chroma_out = s.max(-1) - s.min(-1), o.max(-1) - o.min(-1)
    colourful = chroma_in > min_chroma
    return float(((chroma_out < keep * chroma_in) & colourful).sum() / max(colourful.sum(), 1))


def star_detail(feat_out: dict, feat_in: dict) -> float:
    """Mean ratio of the Siemens star contrast (fundamental) out/in at the radii STAR_RADII."""
    def rings(feat: dict) -> dict[int, float]:
        return {r["radius_px"]: r["michelson_h"] for r in feat["siemens_star"]["rings"]}
    a, b = rings(feat_out), rings(feat_in)
    return float(np.mean([a[r] / b[r] for r in STAR_RADII]))


def distance(out: np.ndarray, ref: np.ndarray) -> dict:
    """Luminance code difference between two results, below the top strip: mean, 99th percentile, maximum."""
    d = np.abs(luma(out[TOP_STRIP:]) - luma(ref[TOP_STRIP:]))
    return {"mean": float(d.mean()), "p99": float(np.percentile(d, 99)), "max": float(d.max())}


def banding(feat: dict) -> dict:
    ramp = feat["ramp_full"]
    return {"codes": ramp["green_codes"], "max_step": ramp["max_code_gap"]}


def evaluate(out: np.ndarray, src: np.ndarray, feat_out: dict, feat_in: dict, layout: dict) -> dict:
    """All metrics of one result against its input."""
    return {
        "mean_change": mean_change(out, src, layout),
        "detail_change": detail_change(out, src, layout),
        "halo_slanted": edge_halo(feat_out["slanted_edge"]),
        "halo_hard": edge_halo(feat_out["hard_edge"]),
        "banding": banding(feat_out),
        "noise_gain": {n: noise_ratio(out, src, layout, n) for n in ("noise_luma4", "noise_luma10", "noise_dark6", "noise_rgb8")},
        "chroma_gain": chroma_ratio(out, src, layout),
        "hue": hue_error(feat_out, feat_in),
        "clipped": clipped_share(out, src),
        "colour_lost": colour_lost(out, src),
        "star": star_detail(feat_out, feat_in),
    }


def passes(metrics: dict, slider: str, sign: int) -> dict[str, bool]:
    """T-ART-1 and T-ART-2 for the slider: banding and halo of the slanted edge."""
    limit = MAX_OVERSHOOT_SHADOWS_PLUS if slider == "SHA" and sign > 0 else MAX_OVERSHOOT
    halo = metrics["halo_slanted"]
    over = max(halo["over_pct"] or 0.0, halo["under_pct"] or 0.0)
    return {
        "T-ART-1": metrics["banding"]["codes"] >= MIN_CODES and metrics["banding"]["max_step"] <= MAX_STEP,
        "T-ART-2": over <= limit and (halo["width_px"] or 0.0) <= MAX_HALO_WIDTH,
    }
