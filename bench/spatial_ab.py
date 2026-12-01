#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""A/B tool for the spatial sliders Sharpness and Vignette (milestone M3, plan steps 13 and 14).

Runs the candidate shaders in bench/candidates/spatial/ on Mesa through the passes of
fructus_render and compares them with the iPhone exports of the measurement series. Candidate d
and the circle moved into the shared chain (core/render, steps 13 and 14); the candidate `chain`
and the shape `chain` render the original through that chain with the slider value, so the numbers
show what the app computes. The other candidates stay for the comparison.
"""

from __future__ import annotations

import argparse
import io
import json
import math
import os
import sys
import time
from dataclasses import dataclass
from pathlib import Path

import numpy as np
from PIL import Image

import fructus_render as fr
from measurements import analysis as aw

PROG = "spatial_ab.py"
CANDIDATES_DIR = Path(__file__).resolve().parent / "candidates" / "spatial"

# --- What the iPhone measurements say --------------------------------------------------------------

REF_SIGMA = 1.72  # px on the long edge of the 4032 px test image
REF_LONG_EDGE = 4032
SHARP_V = (0, 25, 50, 75, 100)
SHARP_AMOUNT = (0.0, 0.81, 1.79, 2.05, 2.21)
PREVIEW_LONG_EDGE = 2048

# slider value -> (mode, strength A or E, r0, r1), measured at +-50 and +-100
VIGNETTE_POINTS = {50: ("dark", 0.83, 0.47, 1.06), 100: ("dark", 0.955, 0.46, 1.00),
                   -50: ("bright", 2.2, 0.63, 1.16), -100: ("bright", 2.5, 0.62, 1.12)}


def sharp_amount(v: float) -> float:
    """Amount of the unsharp mask at slider value v (0..100): the measured points, linear between."""
    return float(np.interp(v, SHARP_V, SHARP_AMOUNT))


def sharp_sigma(width: int, height: int, relative: bool = True, sigma: float = REF_SIGMA) -> float:
    """Blur radius in px: measured on the 4032 px image, scaled with the long edge of the output."""
    return sigma * max(width, height) / REF_LONG_EDGE if relative else sigma


def vignette_params(v: float) -> tuple[str, float, float, float]:
    """(mode, strength, r0, r1) for slider value v: the measured points, linear between.

    Between 0 and +-50 the strength falls linearly to 0 and r0, r1 stay at the +-50 values.
    """
    if v == 0:
        return "dark", 0.0, VIGNETTE_POINTS[50][2], VIGNETTE_POINTS[50][3]
    sign = 1 if v > 0 else -1
    a, hi = abs(v), (VIGNETTE_POINTS[50 * sign], VIGNETTE_POINTS[100 * sign])
    mode = hi[0][0]
    if a <= 50:
        return mode, hi[0][1] * a / 50, hi[0][2], hi[0][3]
    f = (a - 50) / 50
    return mode, *(hi[0][i] + f * (hi[1][i] - hi[0][i]) for i in (1, 2, 3))


def vignette_gain(v: float, r: np.ndarray) -> np.ndarray:
    """The gain on linear light at normalised radius r (reference of the shader)."""
    mode, s, r0, r1 = vignette_params(v)
    t = np.clip((r - r0) / (r1 - r0), 0.0, 1.0)
    w = (1 - np.cos(np.pi * t)) / 2
    return 1 - s * w if mode == "dark" else 2.0 ** (s * w)


# --- Candidates ------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Sharpen:
    name: str
    text: str
    per_channel: bool = False
    encoded: bool = True  # work on sRGB-encoded values (False: linear light)
    threshold: float = 0.0  # in codes
    halo: float = 0.0  # k of the halo limit, 0 = off
    halo_radius: int = 3
    limit: float = 0.0  # cut of the detail in codes, 0 = off


SHARPEN = {c.name: c for c in (
    Sharpen("a", "luma Y' of the encoded colours"),
    Sharpen("a-thr", "as a, threshold 2 codes", threshold=2.0),
    Sharpen("a-lin", "as a, but on linear light", encoded=False),
    Sharpen("b", "per channel, encoded", per_channel=True),
    Sharpen("c", "as a, halo limit 0.4 of the local range", halo=0.4),
    Sharpen("d", "as a, detail cut to 21 codes", limit=21.0),
    Sharpen("chain", "candidate d as the shared render chain runs it (slider value, not amount)"),
)}
SHAPES = {"circle": 0, "ellipse": 1}
CHAIN = "chain"  # the name of the candidate and of the vignette shape that run the shared chain

CLASSES = {"noise": ("noise_luma4", "noise_luma10", "noise_dark6"), "noise rgb": ("noise_rgb8",),
           "steps": ("contrast_steps",), "edges": ("slanted_edge", "hard_edge"),
           "star": ("siemens_star",), "lines": ("lines_dark_on_light", "lines_light_on_dark")}


# --- GL driver -------------------------------------------------------------------------------------

class Runner:
    """The chain passes linearize and output of fructus_render with candidate passes in between."""

    def __init__(self) -> None:
        self.r = fr.Renderer()
        self.gl = fr.gl
        vertex = (fr.SHADER_DIR / "fullscreen.vert").read_text(encoding="utf-8")
        self.progs = {f.stem: fr.Renderer._program(vertex, f.read_text(encoding="utf-8"), f.name)
                      for f in sorted(CANDIDATES_DIR.glob("*.frag"))}
        self.chain = dict(self.r.passes)
        self.made: list[int] = []

    @property
    def device(self) -> str:
        return self.r.renderer_name

    def _f16(self, w: int, h: int) -> int:
        gl = self.gl
        tex = fr.Renderer._texture(w, h, gl.GL_RGBA16F, gl.GL_RGBA, gl.GL_HALF_FLOAT, None)
        self.made.append(tex)
        return tex

    def _pass(self, program: int, inputs: list[tuple[str, int]], w: int, h: int, target: int,
              uniforms: dict) -> None:
        gl = self.gl
        gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.r.fbo)
        gl.glFramebufferTexture2D(gl.GL_FRAMEBUFFER, gl.GL_COLOR_ATTACHMENT0, gl.GL_TEXTURE_2D, target, 0)
        if gl.glCheckFramebufferStatus(gl.GL_FRAMEBUFFER) != gl.GL_FRAMEBUFFER_COMPLETE:
            raise fr.RenderError("the render target is incomplete")
        gl.glViewport(0, 0, w, h)
        gl.glUseProgram(program)
        for unit, (name, tex) in enumerate(inputs):
            gl.glActiveTexture(gl.GL_TEXTURE0 + unit)
            gl.glBindTexture(gl.GL_TEXTURE_2D, tex)
            gl.glUniform1i(gl.glGetUniformLocation(program, name), unit)
        for key, value in uniforms.items():
            loc = gl.glGetUniformLocation(program, key)
            if loc < 0:
                continue
            if isinstance(value, (bool, int, np.integer)):
                gl.glUniform1i(loc, int(value))
            elif isinstance(value, (float, np.floating)):
                gl.glUniform1f(loc, float(value))
            elif all(isinstance(x, (int, np.integer)) for x in value):
                gl.glUniform2i(loc, *map(int, value))
            elif len(value) == 2:
                gl.glUniform2f(loc, *map(float, value))
            else:
                gl.glUniform3f(loc, *map(float, value))
        gl.glBindVertexArray(self.r.vao)
        gl.glDrawArrays(gl.GL_TRIANGLES, 0, 3)

    def sharpen_stage(self, cand: Sharpen, amount: float, sigma: float):
        def stage(cur: int, w: int, h: int) -> int:
            enc, tmp, blur, out = (self._f16(w, h) for _ in range(4))
            self._pass(self.progs["sharpen_encode"], [("u_src", cur)], w, h, enc,
                       {"u_luma": fr.LUMA["srgb"], "u_encoded": int(cand.encoded)})
            self._pass(self.progs["sharpen_blur"], [("u_src", enc)], w, h, tmp,
                       {"u_dir": (1, 0), "u_sigma": sigma})
            self._pass(self.progs["sharpen_blur"], [("u_src", tmp)], w, h, blur,
                       {"u_dir": (0, 1), "u_sigma": sigma})
            scale = 1 / 255 if cand.encoded else 1.0  # threshold given in codes
            self._pass(self.progs["sharpen_apply"], [("u_src", cur), ("u_enc", enc), ("u_blur", blur)], w, h, out,
                       {"u_mode": int(cand.per_channel), "u_encoded": int(cand.encoded), "u_amount": amount,
                        "u_threshold": cand.threshold * scale, "u_halo": cand.halo, "u_limit": cand.limit * scale,
                        "u_haloRadius": cand.halo_radius})
            return out
        return stage

    def vignette_stage(self, v: float, shape: str = "circle", full: tuple[int, int] | None = None,
                       origin: tuple[int, int] = (0, 0)):
        mode, strength, r0, r1 = vignette_params(v)

        def stage(cur: int, w: int, h: int) -> int:
            out = self._f16(w, h)
            self._pass(self.progs["vignette"], [("u_src", cur)], w, h, out,
                       {"u_full": full or (w, h), "u_origin": origin, "u_mode": int(mode == "bright"),
                        "u_shape": SHAPES[shape], "u_strength": strength, "u_r0": r0, "u_r1": r1})
            return out
        return stage

    def through_chain(self, codes: np.ndarray, sliders: dict) -> np.ndarray:
        """The 8-bit codes the shared render chain makes of sRGB codes, without dither."""
        h, w = codes.shape[:2]
        rgba = np.ascontiguousarray(np.dstack([codes, np.full((h, w), 255, np.uint8)]))
        return self.r.render(rgba, fr.Params(sliders=sliders, dither=0.0))[1][..., :3].copy()

    def run(self, codes: np.ndarray, stages: list, dither: float = 0.0, want_linear: bool = False):
        """Linearize, stages, output. Returns (8-bit codes, seconds of the stages, linear float32 or None)."""
        gl = self.gl
        h, w = codes.shape[:2]
        rgba = np.ascontiguousarray(np.dstack([codes, np.full((h, w), 255, np.uint8)]))
        try:
            src = fr.Renderer._texture(w, h, gl.GL_RGBA8, gl.GL_RGBA, gl.GL_UNSIGNED_BYTE, rgba)
            self.made.append(src)
            cur = self._f16(w, h)
            self._pass(self.chain["linearize"], [("u_src", src)], w, h, cur, {"u_transfer": 0})
            gl.glFinish()
            t0 = time.perf_counter()
            for stage in stages:
                cur = stage(cur, w, h)
            gl.glFinish()
            seconds = time.perf_counter() - t0
            linear = None
            if want_linear:
                gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.r.fbo)
                gl.glFramebufferTexture2D(gl.GL_FRAMEBUFFER, gl.GL_COLOR_ATTACHMENT0, gl.GL_TEXTURE_2D, cur, 0)
                linear = fr._read(w, h, gl.GL_FLOAT, np.float32)
            dst = fr.Renderer._texture(w, h, gl.GL_RGBA8, gl.GL_RGBA, gl.GL_UNSIGNED_BYTE, None)
            self.made.append(dst)
            self._pass(self.chain["output"], [("u_src", cur)], w, h, dst,
                       {"u_transfer": 0, "u_luma": fr.LUMA["srgb"], "u_origin": (0, 0), "u_ditherAmount": dither})
            out = fr._read(w, h, gl.GL_UNSIGNED_BYTE, np.uint8)
            return out[..., :3].copy(), seconds, linear
        finally:
            gl.glDeleteTextures(len(self.made), np.array(self.made, np.uint32))
            self.made = []

    def time_stages(self, w: int, h: int, make_stages, repeats: int = 9) -> float:
        """Median seconds of the stages on a w x h texture of noise (upload and read-back excluded)."""
        gl = self.gl
        rng = np.random.default_rng(1)
        data = rng.random((h, w, 4), dtype=np.float32)
        times = []
        try:
            for _ in range(repeats + 1):  # the first run warms up
                cur = fr.Renderer._texture(w, h, gl.GL_RGBA16F, gl.GL_RGBA, gl.GL_FLOAT, data)
                self.made.append(cur)
                gl.glFinish()
                t0 = time.perf_counter()
                for stage in make_stages():
                    cur = stage(cur, w, h)
                gl.glFinish()
                times.append(time.perf_counter() - t0)
        finally:
            gl.glDeleteTextures(len(self.made), np.array(self.made, np.uint32))
            self.made = []
        return float(np.median(times[1:]))


# --- Measures --------------------------------------------------------------------------------------

def enc_codes(pic: aw.Pic, rect) -> np.ndarray:
    """Codes (float, sRGB curve of linear sRGB primaries) of a region of a decoded picture."""
    x, y, w, h = rect
    return aw.enc8(pic.rgb(x, y, w, h))


def export_like(codes: np.ndarray, qtables) -> aw.Pic:
    """What the Photos export would make of sRGB codes: Display P3, JPEG 4:2:0 with the same tables."""
    lin = aw.SRGB_LUT[codes]
    p3 = np.clip(lin @ np.linalg.inv(aw.P3_TO_SRGB.astype(np.float64)).T.astype(np.float32), 0.0, 1.0)
    enc = np.rint(255 * np.where(p3 <= 0.0031308, p3 * 12.92, 1.055 * p3 ** (1 / 2.4) - 0.055)).astype(np.uint8)
    buf = io.BytesIO()
    Image.fromarray(enc).save(buf, "JPEG", qtables=qtables, subsampling=2)
    buf.seek(0)
    return aw.Pic(np.asarray(Image.open(buf).convert("RGB")), "Display P3")


def region_rms(a: aw.Pic, b: aw.Pic, rects: list, margin: int = 0) -> float:
    """RMS difference in code steps over all channels of the regions."""
    total, count = 0.0, 0
    for x, y, w, h in rects:
        r = (x + margin, y + margin, w - 2 * margin, h - 2 * margin)
        d = enc_codes(a, r) - enc_codes(b, r)
        total += float((d ** 2).sum())
        count += d.size
    return math.sqrt(total / count)


def feature_rects(layout: dict, names: tuple[str, ...]) -> list:
    by_name = {f["name"]: f for f in layout["features"]}
    return [by_name[n]["rect"] for n in names]


def halo(pic: aw.Pic, layout: dict) -> dict:
    """Overshoot and undershoot of the slanted edge as fractions of its contrast, in codes."""
    feat = next(f for f in layout["features"] if f["name"] == "slanted_edge")
    res = aw.MEASURES["edge"](pic, feat, None)
    pos = res["pos0"] + res["dpos"] * np.arange(len(res["esf"]))
    codes = aw.enc8(np.array(res["esf"], np.float64))
    lo, hi = float(aw.enc8(res["low"])), float(aw.enc8(res["high"]))
    near = (pos >= 0) & (pos < aw.NEAR)
    far = (pos >= -aw.NEAR) & (pos < 0)
    return {"over": (np.nanmax(codes[near]) - hi) / (hi - lo), "under": (lo - np.nanmin(codes[far])) / (hi - lo),
            "over_pct": res["overshoot_pct"], "under_pct": res["undershoot_pct"]}


def noise_gain(pic: aw.Pic, ref: aw.Pic, layout: dict) -> float:
    """Standard deviation of the luma noise patch (sigma 10) after, over before, in codes."""
    r = feature_rects(layout, ("noise_luma10",))[0]
    m = 10
    box = (r[0] + m, r[1] + m, r[2] - 2 * m, r[3] - 2 * m)
    return float(pic.codes(*box)[..., 1].std() / ref.codes(*box)[..., 1].std())


def box_mean(a: np.ndarray, n: int) -> np.ndarray:
    h, w = (a.shape[0] // n) * n, (a.shape[1] // n) * n
    return a[:h, :w].reshape(h // n, n, w // n, n, *a.shape[2:]).mean(axis=(1, 3))


# --- Input -----------------------------------------------------------------------------------------

def find_exports(manifest: dict, base: Path, results: list[Path], ids: list[str]) -> dict[str, dict]:
    """Finds the iPhone export of every id in the result folders by the code printed in the image."""
    sizes = {tuple(v["size"]): k for k, v in manifest["layouts"].items()}
    by_index = {r["index"]: r for r in manifest["images"]}
    wanted = set(ids)
    found: dict[str, dict] = {}
    for path in aw.collect(results):
        if not wanted - found.keys():
            break
        pic = aw.open_pic(path, sizes)
        if pic is None:
            continue
        layout = manifest["layouts"][sizes[tuple(pic.size)]]
        rec = by_index.get(aw.read_code(pic.arr, layout["id_code"]))
        if rec is None or rec["id"] not in wanted or rec["id"] in found:
            continue
        orig = aw.open_pic(base / rec["files"][0]["file"], {tuple(layout["size"]): rec["layout"]})
        with Image.open(path) as im:
            qt = im.quantization
        found[rec["id"]] = {"rec": rec, "export": pic, "original": orig, "qtables": qt, "layout": layout}
        print(f"found {rec['id']} in {path.name}", file=sys.stderr)
    missing = [i for i in ids if i not in found]
    if missing:
        raise ValueError("no export found for " + ", ".join(missing))
    return found


def slider_value(rec: dict) -> int:
    return rec["edits"][0]["value"]


# --- Output ----------------------------------------------------------------------------------------

class Style:
    """Colour only on a terminal; one tone per role."""

    def __init__(self, stream) -> None:
        self.on = stream.isatty() and "NO_COLOR" not in os.environ and os.environ.get("TERM") != "dumb"

    def _w(self, code: str, text: str) -> str:
        return f"\033[{code}m{text}\033[0m" if self.on else text

    def head(self, text: str) -> str:
        return self._w("1", text)

    def dim(self, text: str) -> str:
        return self._w("2", text)

    def good(self, text: str) -> str:
        return self._w("32", text)

    def bad(self, text: str) -> str:
        return self._w("31", text)


def table(rows: list[list[str]], header: list[str], style: Style) -> str:
    cols = [header] + rows
    widths = [max(len(r[i]) for r in cols) for i in range(len(header))]

    def line(r: list[str]) -> str:
        return "  ".join(c.ljust(widths[i]) if i == 0 else c.rjust(widths[i]) for i, c in enumerate(r))
    return "\n".join([style.head(line(header))] + [line(r) for r in rows])


# --- Commands --------------------------------------------------------------------------------------

def cmd_sharpness(args) -> int:
    style = Style(sys.stdout)
    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    ids = args.ids or ["A45", "A46", "A47", "A48"]
    data = find_exports(manifest, args.manifest.resolve().parent, args.results, ids)
    runner = Runner()
    names = args.candidates or list(SHARPEN)
    print(f"Device: {runner.device}   sigma {args.sigma} px at 4032 px, relative to the long edge")
    per_class: dict[str, dict[str, list[float]]] = {n: {c: [] for c in CLASSES} for n in names}
    halos: dict[str, list[tuple]] = {n: [] for n in names}
    gains: dict[str, list[float]] = {n: [] for n in names}
    ref_halo, ref_gain = [], []
    for i in ids:
        d = data[i]
        v = slider_value(d["rec"])
        layout = d["layout"]
        ref_halo.append(halo(d["export"], layout))
        ref_gain.append(noise_gain(d["export"], d["original"], layout))
        for n in names:
            cand = SHARPEN[n]
            h, w = d["original"].arr.shape[:2]
            if n == CHAIN:
                out = runner.through_chain(d["original"].arr, {"sharpness": v})
            else:
                stage = runner.sharpen_stage(cand, sharp_amount(v), sharp_sigma(w, h, True, args.sigma))
                out, _, _ = runner.run(d["original"].arr, [stage])
            raw = aw.Pic(out, "sRGB")
            emu = export_like(out, d["qtables"])
            for c, feats in CLASSES.items():
                per_class[n][c].append(region_rms(emu, d["export"], feature_rects(layout, feats), 4))
            halos[n].append(halo(raw, layout))
            gains[n].append(noise_gain(raw, d["original"], layout))
            print(f"  {i} v{v} {n} done", file=sys.stderr)
    vs = [slider_value(data[i]["rec"]) for i in ids]
    print("\n" + style.head("RMS error against the iPhone export, code steps, mean over v " + "/".join(map(str, vs))))
    rows = []
    for n in names:
        means = [float(np.mean(per_class[n][c])) for c in CLASSES]
        rows.append([n, *[f"{m:.2f}" for m in means]])
    print(table(rows, ["candidate", *CLASSES], style))
    print("\n" + style.head("Halo at the 60/190 edge: overshoot / undershoot as a fraction of the contrast, per v"))
    rows = [["iPhone", *[f"{h['over']:.2f} / {h['under']:.2f}" for h in ref_halo]]]
    rows += [[n, *[f"{h['over']:.2f} / {h['under']:.2f}" for h in halos[n]]] for n in names]
    print(table(rows, ["", *[f"v{v}" for v in vs]], style))
    print("\n" + style.head("Noise gain (sigma 10 patch, std after / before), per v"))
    rows = [["iPhone", *[f"{g:.2f}" for g in ref_gain]]] + [[n, *[f"{g:.2f}" for g in gains[n]]] for n in names]
    print(table(rows, ["", *[f"v{v}" for v in vs]], style))
    return 0


def background_bins(pic: aw.Pic, idx) -> tuple[np.ndarray, np.ndarray]:
    res = aw.m_background(pic, idx)
    return np.array([np.nan if x is None else x for x in res["y"]]), np.array(res["n"])


def fit_vignette(r: np.ndarray, y_in: np.ndarray, y_out: np.ndarray, mode: str, start) -> tuple:
    """Least squares in code steps of (strength, r0, r1) of the cosine ramp, coordinate search."""
    ok = np.isfinite(y_out)

    def cost(p) -> float:
        s, r0, r1 = p
        if r1 <= r0 + 0.02:
            return 1e9
        t = np.clip((r - r0) / (r1 - r0), 0, 1)
        w = (1 - np.cos(np.pi * t)) / 2
        g = 1 - s * w if mode == "dark" else 2.0 ** (s * w)
        return float(np.sqrt(np.mean((aw.enc8(y_in[ok] * g[ok]) - aw.enc8(y_out[ok])) ** 2)))
    p, c = list(start), cost(start)
    for step in (0.1, 0.05, 0.02, 0.01, 0.005, 0.002):
        improved = True
        while improved:
            improved = False
            for k in range(3):
                for sign in (-1, 1):
                    q = list(p)
                    q[k] += sign * step
                    cq = cost(q)
                    if cq < c - 1e-9:
                        p, c, improved = q, cq, True
    return tuple(p), c


def cmd_vignette(args) -> int:
    style = Style(sys.stdout)
    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    ids = args.ids or ["A57", "A58", "A59", "A60"]
    data = find_exports(manifest, args.manifest.resolve().parent, args.results, ids)
    runner = Runner()
    print(f"Device: {runner.device}")
    rows, fit_rows = [], []
    for i in ids:
        d = data[i]
        v = slider_value(d["rec"])
        layout = d["layout"]
        idx = aw.background_mask(d["original"], layout)
        y_ref, n = background_bins(d["export"], idx)
        y_in, _ = background_bins(d["original"], idx)
        use = n > 50
        h, w = d["original"].arr.shape[:2]
        r = (np.arange(aw.VIGNETTE_BINS) + 0.5) / aw.VIGNETTE_BINS
        for shape in (*SHAPES, CHAIN):
            if shape == CHAIN:
                out = runner.through_chain(d["original"].arr, {"vignette": v})
            else:
                out, _, _ = runner.run(d["original"].arr, [runner.vignette_stage(v, shape)])
            y_c, _ = background_bins(aw.Pic(out, "sRGB"), idx)
            e = aw.enc8(y_c[use]) - aw.enc8(y_ref[use])
            rows.append([f"v{v:+d}", shape, f"{np.abs(e).max():.2f}", f"{np.sqrt(np.mean(e ** 2)):.2f}",
                         f"{np.mean(np.abs(aw.enc8(y_c[use]) - aw.enc8(y_ref[use]))):.2f}"])
        mode, s, r0, r1 = vignette_params(v)
        p, c = fit_vignette(r[use], y_in[use], y_ref[use], mode, (s, r0, r1))
        fit_rows.append([f"v{v:+d}", f"{s:.3f} {r0:.2f} {r1:.2f}", f"{p[0]:.3f} {p[1]:.2f} {p[2]:.2f}", f"{c:.2f}"])
        print(f"  {i} done", file=sys.stderr)
    print("\n" + style.head("Radial profile of the flat background, error against the iPhone, code steps"))
    print(table(rows, ["v", "shape", "max", "rms", "mean abs"], style))
    print("\n" + style.head("Refit of strength, r0, r1 to the same profile"))
    print(table(fit_rows, ["v", "table", "refit", "rms"], style))
    return 0


def banding(runner: Runner, code: int, v: int, dither: float, size=(1536, 2048)) -> dict:
    """Error of the 8-bit result against the unrounded value, on a flat grey image."""
    h, w = size
    flat = np.full((h, w, 3), code, np.uint8)
    out, _, lin = runner.run(flat, [runner.vignette_stage(v)], dither=dither, want_linear=True)
    ideal = np.clip(aw.enc8(lin[..., :3].astype(np.float64)), 0, 255)
    err = out.astype(np.float64) - ideal
    avg = box_mean(err, 8)
    row = out[h // 2, :, 1].astype(int)
    return {"distinct": int(len(np.unique(out[..., 1]))), "rms8": float(np.sqrt(np.mean(avg ** 2))),
            "jump": int(np.abs(np.diff(row)).max())}


def cmd_bands(args) -> int:
    style = Style(sys.stdout)
    runner = Runner()
    print(f"Device: {runner.device}")
    rows = []
    for code in (40, 118, 200):
        for v in (-100, 50, 100):
            for dither in (0.0, 1.0):
                b = banding(runner, code, v, dither)
                rows.append([str(code), f"{v:+d}", f"{dither:.0f}", str(b["distinct"]), f"{b['rms8']:.3f}",
                             str(b["jump"])])
    print(style.head("Vignette on flat grey: distinct codes, error after averaging 8 x 8 pixels (rms8, code steps),"
                     " largest jump between neighbours on the centre row"))
    print(table(rows, ["grey", "v", "dither", "codes", "rms8", "jump"], style))
    return 0


def smooth_test_image(width: int = 4032, height: int = 3024, seed: int = 7) -> np.ndarray:
    """A band-limited 1/f field with soft edges: content that survives a 2:1 downscale."""
    rng = np.random.default_rng(seed)
    fy = np.fft.fftfreq(height)[:, None]
    fx = np.fft.rfftfreq(width)[None, :]
    f = np.hypot(fx, fy)
    spec = (rng.standard_normal((height, f.shape[1])) + 1j * rng.standard_normal((height, f.shape[1])))
    spec = spec / np.maximum(f, 1 / 400) ** 1.4 * np.exp(-((f / 0.12) ** 4))
    field = np.fft.irfft2(spec, s=(height, width)).astype(np.float32)
    field *= 45 / field.std()
    yy, xx = np.mgrid[0:height, 0:width].astype(np.float32)
    for cx, cy, rad, amp in ((0.3, 0.4, 0.2, 60), (0.7, 0.6, 0.15, -60), (0.5, 0.2, 0.1, 50)):
        d = np.hypot(xx - cx * width, yy - cy * height) - rad * width
        field += amp / (1 + np.exp(np.clip(d / 1.2, -30, 30)))  # an edge about 3 px wide
    return np.clip(np.rint(118 + field), 0, 255).astype(np.uint8)[..., None].repeat(3, axis=2)


def resize(codes: np.ndarray, long_edge: int) -> np.ndarray:
    h, w = codes.shape[:2]
    k = long_edge / max(h, w)
    return np.asarray(Image.fromarray(codes).resize((round(w * k), round(h * k)), Image.Resampling.BOX))


def cmd_scale(args) -> int:
    style = Style(sys.stdout)
    runner = Runner()
    if args.image:
        full = np.asarray(Image.open(args.image).convert("RGB"))
        full = resize(full, 4032) if max(full.shape[:2]) > 4032 else full
    else:
        full = smooth_test_image()
    h, w = full.shape[:2]
    small = resize(full, PREVIEW_LONG_EDGE)
    sh, sw = small.shape[:2]
    print(f"Device: {runner.device}   image {w} x {h}, preview {sw} x {sh}")
    rows = []
    for n in ("a", "d"):
        cand = SHARPEN[n]
        for v in (50, 100):
            amount = sharp_amount(v)
            out_full, _, _ = runner.run(full, [runner.sharpen_stage(cand, amount, sharp_sigma(w, h))])
            reference = resize(out_full, PREVIEW_LONG_EDGE)
            for relative in (True, False):
                out_small, _, _ = runner.run(small, [runner.sharpen_stage(cand, amount, sharp_sigma(sw, sh, relative))])
                d = out_small.astype(np.float64) - reference
                rows.append([n, f"v{v}", "relative" if relative else "absolute",
                             f"{np.sqrt(np.mean(d ** 2)):.2f}", f"{np.percentile(np.abs(d), 99.9):.1f}", f"{np.abs(d).max():.0f}"])
        print(f"  {n} done", file=sys.stderr)
    print("\n" + style.head("Preview (sharpened at 2048 px) against export (sharpened at full size, then scaled to 2048 px), code steps"))
    print(table(rows, ["cand", "v", "radius", "rms", "p99.9", "max"], style))
    return 0


def cmd_time(args) -> int:
    style = Style(sys.stdout)
    runner = Runner()
    print(f"Device: {runner.device}")
    rows = []
    sizes = {"preview 2048 px": (2048, 1536), "12 MP": (4032, 3024), "50 MP": (8160, 6120)}
    for label, (w, h) in sizes.items():
        sigma = sharp_sigma(w, h)
        row = [label]
        for n in ("a", "b", "c", "d"):
            t = runner.time_stages(w, h, lambda n=n, s=sigma: [runner.sharpen_stage(SHARPEN[n], 1.79, s)])
            row.append(f"{t * 1000:.1f}")
        t = runner.time_stages(w, h, lambda: [runner.vignette_stage(50)])
        row.append(f"{t * 1000:.1f}")
        rows.append(row)
    print(style.head("GPU time of the candidate passes, ms, median of 9"))
    print(table(rows, ["size", "sharpen a", "sharpen b", "sharpen c", "sharpen d", "vignette"], style))
    return 0


# --- Command line ----------------------------------------------------------------------------------

HELP = f"""Usage: {PROG} COMMAND [OPTIONS]

Compare the candidate shaders for Sharpness and Vignette with the iPhone exports.

Examples:
  Sharpness against the iPhone:
    {PROG} sharpness --manifest MANIFEST --results EXPORT_DIR
  Vignette against the iPhone:
    {PROG} vignette --manifest MANIFEST --results EXPORT_DIR
  Banding and GPU time, without private data:
    {PROG} bands
    {PROG} time

Commands:
  sharpness  Compare the unsharp-mask candidates a, a-thr, a-lin, b, c, d and chain with A45 to A48
  vignette   Compare the circle, the ellipse and the chain with A57 to A60 and refit the ramp
  scale      Compare the preview with the export for a radius relative or absolute
  bands      Measure banding of the vignette with and without dither
  time       Time the candidate passes at 2048 px, 12 MP and 50 MP

Options:
  --manifest FILE   manifest.json of the test images
  --results DIR     folder with the iPhone exports; repeat for more folders
  --ids ID,ID       images to use instead of the default
  --candidates A,B  sharpness candidates to run
  --sigma PX        blur radius at 4032 px, default {REF_SIGMA}
  --image FILE      image for scale instead of the synthetic one
  -h, --help        show this help; --help all shows the notes
"""

HELP_ALL = f"""
Notes:
  The shaders are the files in bench/candidates/spatial/. The tool renders on the GPU with Mesa
  EGL, passes linearize and output come from core/render. Results are code steps of the 8-bit
  sRGB values of linear sRGB light. The candidates are compared after a Display P3 JPEG
  round trip with the quantisation tables of the iPhone export (4:2:0), so the chroma loss of the
  export does not count as error. Needs numpy, Pillow and PyOpenGL.
  Exit 0 on success, 1 on error, 2 on wrong usage.
"""


class Parser(argparse.ArgumentParser):
    def error(self, message: str):
        print(f"{PROG}: error: {message}\nTry '{PROG} --help'.", file=sys.stderr)
        raise SystemExit(2)


def parse(argv: list[str]) -> argparse.Namespace:
    p = Parser(prog=PROG, add_help=False)
    p.add_argument("command", choices=["sharpness", "vignette", "scale", "bands", "time"])
    p.add_argument("--manifest", type=Path)
    p.add_argument("--results", type=Path, action="append")
    p.add_argument("--ids", type=lambda s: s.split(","))
    p.add_argument("--candidates", type=lambda s: s.split(","))
    p.add_argument("--sigma", type=float, default=REF_SIGMA)
    p.add_argument("--image", type=Path)
    args = p.parse_args(argv)
    if args.command in ("sharpness", "vignette") and not (args.manifest and args.results):
        p.error(f"{args.command} needs --manifest and --results")
    for n in args.candidates or []:
        if n not in SHARPEN:
            p.error(f"unknown candidate {n}; choose from {', '.join(SHARPEN)}")
    return args


def main(argv: list[str]) -> int:
    if argv and argv[0] in ("-h", "--help"):
        print(HELP + (HELP_ALL if argv[1:2] == ["all"] else ""), end="")
        return 0
    args = parse(argv)
    try:
        return {"sharpness": cmd_sharpness, "vignette": cmd_vignette, "scale": cmd_scale,
                "bands": cmd_bands, "time": cmd_time}[args.command](args)
    except (OSError, ValueError, fr.RenderError, KeyError) as error:
        print(f"{PROG}: error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
