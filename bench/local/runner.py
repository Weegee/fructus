# SPDX-License-Identifier: GPL-3.0-or-later
"""The `run` step: calibrates every candidate to the phone result and measures it, per slider value."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Callable

import numpy as np
from PIL import Image

from . import metrics as mt
from .gpu import Gpu
from .pipelines import CANDIDATES, LOCKED_STRENGTH, STRENGTH_MAX, Job

# Slider code: values of the measurement series that this benchmark covers
VALUES = {"SHA": (50, 100), "BRL": (-100, -50, 50, 100), "DEF": (25, 50, 75, 100), "NRD": (25, 50, 75, 100)}
PREVIEW_EDGE = 2048
BISECTIONS = 14


def log(message: str) -> None:
    print(message, file=sys.stderr, flush=True)


def target_function(slider: str, layout: dict, src: np.ndarray) -> Callable[[np.ndarray], float]:
    """What the strength is calibrated on: the mean luminance change (Shadows, Brilliance), the mean absolute
    change at edges, star and lines (Definition), the remaining luminance noise of the sigma 4 patch."""
    if slider in ("SHA", "BRL"):
        return lambda out: mt.mean_change(out, src, layout)
    if slider == "DEF":
        return lambda out: mt.detail_change(out, src, layout)
    return lambda out: mt.noise_ratio(out, src, layout, "noise_luma4")


def calibrate(render: Callable[[float], np.ndarray], value_of: Callable[[np.ndarray], float], target: float,
              s_max: float) -> tuple[float, float, bool]:
    """Bisection for the strength whose value reaches the target; returns (strength, value, reached)."""
    lo, hi = 0.0, s_max
    v_lo, v_hi = value_of(render(lo)), value_of(render(hi))
    rising = v_hi > v_lo
    if not (min(v_lo, v_hi) <= target <= max(v_lo, v_hi)):
        return (hi, v_hi, False) if abs(v_hi - target) < abs(v_lo - target) else (lo, v_lo, False)
    best = (lo, v_lo)
    for _ in range(BISECTIONS):
        mid = (lo + hi) / 2
        v_mid = value_of(render(mid))
        best = (mid, v_mid)
        if (v_mid < target) == rising:
            lo = mid
        else:
            hi = mid
    return best[0], best[1], True


def find_records(manifest: dict, sliders: list[str]) -> list[dict]:
    wanted = {(c, v) for c in sliders for v in VALUES[c]}
    found = []
    for rec in manifest["images"]:
        edit = rec["edits"][0] if len(rec["edits"]) == 1 else None
        if edit and rec["block"] == "A" and (edit["code"], edit["value"]) in wanted:
            found.append(rec)
    return found


def load_input(data: Path, rec: dict) -> np.ndarray:
    with Image.open(data / rec["files"][0]["file"]) as im:
        return np.ascontiguousarray(np.asarray(im.convert("RGB")))


def resize(rgb: np.ndarray, edge: int) -> np.ndarray:
    h, w = rgb.shape[:2]
    scale = edge / max(w, h)
    size = (round(w * scale), round(h * scale))
    return np.asarray(Image.fromarray(rgb).resize(size, Image.LANCZOS))


def rgba(rgb: np.ndarray) -> np.ndarray:
    out = np.empty(rgb.shape[:2] + (4,), np.uint8)
    out[..., :3], out[..., 3] = rgb, 255
    return out


def run(data: Path, measured: Path, out: Path, sliders: list[str], gpu: Gpu | None = None) -> dict:
    manifest = json.loads((data / "manifest.json").read_text(encoding="utf-8"))
    layout = manifest["layouts"]["master"]
    results = json.loads(measured.read_text(encoding="utf-8"))["images"]
    gpu = gpu or Gpu()
    (out / "render").mkdir(parents=True, exist_ok=True)
    doc = {"gpu": gpu.renderer_name, "version": gpu.version, "records": {}}
    if (out / "results.json").is_file():  # a run of some sliders keeps the records of the others
        doc["records"] = json.loads((out / "results.json").read_text(encoding="utf-8"))["records"]
    records = find_records(manifest, sliders)
    for n, rec in enumerate(records, 1):
        edit = rec["edits"][0]
        slider, value = edit["code"], edit["value"]
        sign = 1 if value > 0 else -1
        phone_path = results.get(rec["id"], {}).get("file")
        log(f"[{n}/{len(records)}] {rec['id']} {slider} {value:+d}")
        src = load_input(data, rec)
        feat_in = mt.measure(src, layout)
        phone = mt.phone_to_srgb(phone_path) if phone_path else None
        if phone is None:
            log(f"{rec['id']}: no phone result, skipped")
            continue
        value_of = target_function(slider, layout, src)
        target = value_of(phone)
        entry = {"slider": slider, "value": value, "target": target, "candidates": {},
                 "phone": {"metrics": mt.evaluate(phone, src, mt.measure(phone, layout), feat_in, layout)}}
        entry["phone"]["passes"] = mt.passes(entry["phone"]["metrics"], slider, sign)
        job = Job(gpu, rgba(src))
        preview_src = resize(src, PREVIEW_EDGE)
        preview_job = Job(gpu, rgba(preview_src))
        for cand in CANDIDATES[slider]:
            def render(s: float, cand=cand) -> np.ndarray:
                return job.render(cand, slider, sign, s).rgba[..., :3]
            if cand == "mod" and (slider, value) in LOCKED_STRENGTH:
                s = LOCKED_STRENGTH[(slider, value)]
                got, reached = value_of(render(s)), True
            else:
                s, got, reached = calibrate(render, value_of, target, STRENGTH_MAX[cand])
            res = job.render(cand, slider, sign, s)
            res = job.render(cand, slider, sign, s)  # the second run is the timed one: programs are compiled
            img = np.ascontiguousarray(res.rgba[..., :3])
            m = mt.evaluate(img, src, mt.measure(img, layout), feat_in, layout)
            pv = preview_job.render(cand, slider, sign, s)
            small = resize(img, PREVIEW_EDGE)
            c = {"strength": s, "calibrated_value": got, "reached": reached, "gpu_ms": res.ms,
                 "preview_ms": pv.ms, "metrics": m, "passes": mt.passes(m, slider, sign),
                 "distance_phone": mt.distance(img, phone),
                 "preview_vs_export": {**mt.distance(pv.rgba[..., :3], small),
                                       "mean_signed": float((mt.luma(pv.rgba[..., :3]) - mt.luma(small)).mean())}}
            entry["candidates"][cand] = c
            Image.fromarray(img).save(out / "render" / f"{rec['id']}_{cand}.png")
            log(f"    {cand}: strength {s:.3f}, target {target:+.2f}, got {got:+.2f}, {res.ms:.0f} ms")
        job.close()
        preview_job.close()
        doc["records"][rec["id"]] = entry
        (out / "results.json").write_text(json.dumps(doc, indent=1) + "\n", encoding="utf-8")
    return doc
