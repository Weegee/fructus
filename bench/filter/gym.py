# SPDX-License-Identifier: GPL-3.0-or-later
"""The body filter "Gym" (working title): seven stages on linear light behind one slider s from 0 to 100.

The image shows a person more defined, with filter operations only (no warping) and without a person mask.
Every amount below is the value at s = 100 and scales linearly with s / 100 from neutral:

  1 luma denoise        wavelet shrinkage of luma by the local noise level (bench/kandidaten nr_*), chroma untouched
  2 deeper shadows      offset a(m) on the local mean m of the edge-aware guide, none in the highlights, black point
  3 local contrast      gain k(m) on the detail around the guide, luma only (the guide of the local sliders), mid
                        frequencies: guide scale 5 % of the long edge
  4 fine sharpening     unsharp mask on luma, sigma 1 px at 4032 px, threshold against noise, halo limit
  5 skin                hue pulled towards a warm target (never above a hard limit), richer and a little lighter,
                        part of the sharpening and a small part of the local contrast taken back on skin (gym_finish.frag)
  6 split toning        cool shadows (not on skin), warm highlights, offsets of Oklab (a, b)
  7 vignette            light, cosine ramp

Stages 2 and 3 are one pass (mod_apply.frag with a and k tables, the same pass as the local Shadows and
Definition candidates); stages 5 to 7 are one pass (gym_finish.frag).
"""

from __future__ import annotations

import time
from dataclasses import dataclass, field

import numpy as np

from lokal import pipelines as pl
from lokal.gpu import Tex

from .model import LUMA, FilterGpu, Rendered

GUIDE_EDGE = 0.10      # edges above 0.1 (codes / 255 units) stay edges: epsilon = 0.1^2
SHARPEN_SIGMA_4032 = 1.0  # px at a long edge of 4032, scaled with the size of the source
NODE_MEANS = (8, 40, 72, 104, 136, 168, 200, 232)  # local means of the mod_apply tables, in codes


@dataclass
class GymParams:
    """Values at s = 100."""
    denoise: float = 0.5                  # threshold of the luma wavelet shrinkage (strength of the noise slider)
    shadow_offset: tuple = (-1, -4, -8, -8, -5, -2, -1, 0)    # a(m) in codes at the node means: darker, none at the top
    local_gain: tuple = (0.13, 0.27, 0.34, 0.34, 0.30, 0.25, 0.12, 0.04)  # k(m) - 1: up to 34 % local contrast
    sharpen_amount: float = 1.0
    sharpen_threshold: float = 2.0        # codes: below this, detail is noise and stays
    sharpen_limit: float = 8.0            # codes: halo limit of the detail
    skin_hue: float = 32.0                # degrees, centre of the skin window (Oklab hue)
    skin_warm: float = 16.0               # degrees, largest pull of the skin hue towards skin_target
    skin_target: float = 40.0             # degrees, the hue the pull aims at
    skin_ramp: tuple = (8.0, 24.0)        # degrees below the target: the pull starts and is full here
    skin_hue_max: float = 46.0            # degrees, skin hue never rises above this (limit against orange)
    skin_dark: float = -0.05              # lightness factor 1 - skin_dark: negative lifts the skin a little
    guide_sigma: float = 0.05            # guide scale as a fraction of the long edge (mid frequencies, muscle shapes)
    skin_keep: float = 0.3                # share of the sharpening taken back on skin
    local_share: float = 0.2              # share of that keep that applies to the local contrast (definition)
    flush_keep: float = 0.4               # further share on strongly coloured skin and very bright areas
    skin_chroma: float = 1.37
    dark_chroma: float = 1.15             # the same on dark skin, hair and beards, so those do not turn redder
    chroma: float = 1.10
    shadow_tint: tuple = (-0.004, -0.008)      # cool: towards blue-green
    highlight_tint: tuple = (0.006, 0.015)     # warm: towards orange
    vignette: float = 0.18
    vignette_r0: float = 0.55
    vignette_r1: float = 1.10
    sharpen_sigma_4032: float = SHARPEN_SIGMA_4032
    guide_edge: float = GUIDE_EDGE
    stages: tuple = field(default=(1, 2, 3, 4, 5, 6, 7))

    @staticmethod
    def from_json(data: dict) -> "GymParams":
        """The numbers of the body filter as the app reads them (looks/athletic.json, key `params`)."""
        p = GymParams()
        for key, value in data.items():
            if key == "stages" or not hasattr(p, key):
                raise ValueError(f"gym params: unknown key {key}")
            setattr(p, key, tuple(value) if isinstance(value, list) else value)
        return p

    def to_json(self) -> dict:
        return {k: (list(v) if isinstance(v, tuple) else v) for k, v in self.__dict__.items() if k != "stages"}


def scaled_tables(p: GymParams, t: float) -> tuple[np.ndarray, np.ndarray]:
    """a (0..1 code units) and k of mod_apply at slider fraction t."""
    a = t * np.array(p.shadow_offset, np.float32) / 255.0
    k = 1.0 + t * np.array(p.local_gain, np.float32)
    return a, k


class GymJob(pl.Job):
    """One image on the GPU; renders the gym filter at any s."""

    def guide_of(self, tex: Tex, sigma_frac: float, edge: float) -> tuple[Tex, float]:
        """The guide of the local sliders on another linear texture than the source."""
        keep = self.lin
        self.lin = tex
        try:
            return self.guide(0, sigma_frac, edge)
        finally:
            self.lin = keep

    def denoise_luma(self, strength: float) -> Tex:
        g = self.gpu
        level = g.texture(self.width, self.height, "rgba32f")
        g.draw("nr_prep.frag", level, {"u_src": self.lin})
        nxt = self._smooth(level, 1)
        sigma = self._noise_level(level, nxt)
        acc = None
        k = (float(strength), 0.0, 0.0)
        for i in range(pl.WAVELET_LEVELS):
            new = g.texture(self.width, self.height, "rgba32f")
            g.draw("nr_shrink.frag", new, {"u_a": level, "u_b": nxt, "u_acc": acc or level, "u_sigma": sigma},
                   u_k=k, u_c=pl.WAVELET_C[i], u_first=int(i == 0))
            g.free(level, acc)
            acc, level = new, nxt
            if i + 1 < pl.WAVELET_LEVELS:
                nxt = self._smooth(level, 2 ** (i + 1))
        g.free(sigma)
        out = g.texture(self.width, self.height, "rgba16f", None, linear=True)  # the guide samples it bilinearly
        g.draw("nr_final.frag", out, {"u_a": level, "u_acc": acc}, u_add=1)
        g.free(level, acc)
        return out

    def sharpen(self, src: Tex, amount: float, sigma: float, threshold: float, limit: float) -> Tex:
        g = self.gpu
        w, h = self.width, self.height
        enc, tmp, blur, out = (g.texture(w, h, "rgba16f") for _ in range(4))
        g.draw("spatial/sharpen_encode.frag", enc, {"u_src": src}, u_luma=LUMA, u_encoded=1)
        g.draw("spatial/sharpen_blur.frag", tmp, {"u_src": enc}, u_dir=(1, 0), u_sigma=float(sigma))
        g.draw("spatial/sharpen_blur.frag", blur, {"u_src": tmp}, u_dir=(0, 1), u_sigma=float(sigma))
        g.draw("spatial/sharpen_apply.frag", out, {"u_src": src, "u_enc": enc, "u_blur": blur}, u_mode=0, u_encoded=1,
               u_amount=float(amount), u_threshold=threshold / 255.0, u_halo=0.0, u_limit=limit / 255.0, u_haloRadius=1)
        g.free(enc, tmp, blur)
        return out

    def gym(self, s: float, p: GymParams | None = None) -> Tex:
        """The whole filter at slider value s (0 to 100) on linear light, RGBA16F; the caller frees it."""
        p = p or GymParams()
        g = self.gpu
        t = s / 100.0
        cur = self.lin
        owned: list[Tex] = []

        def keep(tex: Tex) -> Tex:
            owned.append(tex)
            return tex

        if 1 in p.stages and t > 0:
            cur = keep(self.denoise_luma(p.denoise * t))
        base = cur
        if (2 in p.stages or 3 in p.stages) and t > 0:
            a, k = scaled_tables(p, t)
            if 2 not in p.stages:
                a = np.zeros(8, np.float32)
            if 3 not in p.stages:
                k = np.ones(8, np.float32)
            ab, bscale = self.guide_of(cur, p.guide_sigma, p.guide_edge)
            nxt = keep(self._target())
            # The app's own pass (core/render local.frag), as the local sliders use it.
            g.draw("app:local.frag", nxt, {"u_src": cur, "u_ab": ab}, u_srcOrigin=(0, 0),
                   u_srcSize=(self.width, self.height), u_luma=LUMA, u_A=a, u_K=k, u_detailCap=0.0)
            g.free(ab)
            cur = nxt
        mid = cur
        if 4 in p.stages and t > 0:
            sigma = max(0.4, p.sharpen_sigma_4032 * max(self.width, self.height) / 4032)
            cur = keep(self.sharpen(cur, p.sharpen_amount * t, sigma, p.sharpen_threshold, p.sharpen_limit))
        out = self._target()
        full = (self.width, self.height)
        g.draw("app:gym_finish.frag", out, {"u_src": cur, "u_mid": mid, "u_base": base},
               u_localShare=p.local_share, u_skinKeep=p.skin_keep, u_flushKeep=p.flush_keep,
               u_skinHue=p.skin_hue, u_skinWarm=p.skin_warm * t * (5 in p.stages), u_warmTarget=p.skin_target,
               u_warmRamp=tuple(float(v) for v in p.skin_ramp), u_hueMax=p.skin_hue_max,
               u_skinDark=p.skin_dark * t * (5 in p.stages),
               u_skinChroma=1.0 + (p.skin_chroma - 1.0) * t * (5 in p.stages),
               u_darkChroma=1.0 + (p.dark_chroma - 1.0) * t * (5 in p.stages),
               u_chromaGain=1.0 + (p.chroma - 1.0) * t * (5 in p.stages),
               u_shadowTint=tuple(float(v) * t * (6 in p.stages) for v in p.shadow_tint),
               u_highlightTint=tuple(float(v) * t * (6 in p.stages) for v in p.highlight_tint),
               u_vigA=float(p.vignette * t * (7 in p.stages)), u_vigR0=p.vignette_r0, u_vigR1=p.vignette_r1,
               u_srcSize=full, u_srcOrigin=(0, 0))
        g.free(*owned)
        return out

    def render_gym(self, s: float, p: GymParams | None = None) -> Rendered:
        g = self.gpu
        g.finish()
        start = time.perf_counter()
        lin = self.gym(s, p)
        out = g.texture(self.width, self.height, "rgba8")
        g.draw("app:output.frag", out, {"u_src": lin}, u_transfer=0, u_luma=LUMA, u_origin=(0, 0), u_ditherAmount=0.0)
        g.finish()
        ms = (time.perf_counter() - start) * 1000
        g.free(lin)
        rgba = g.read(out)
        g.free(out)
        return Rendered(rgba, ms)
