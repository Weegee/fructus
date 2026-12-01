# SPDX-License-Identifier: GPL-3.0-or-later
"""The candidate pipelines: which passes of bench/candidates/ run in which order for each slider.

Every candidate takes the linear image of the app's linearize pass and returns linear light for the
app's output pass, so the winner can move into core/render/src/main/assets/shader/ unchanged. Radii are
fractions of the long edge: the guide is computed at a fixed analysis size and only applied at full size.
"""

from __future__ import annotations

import math
import time
from dataclasses import dataclass

import numpy as np

from .gpu import Gpu, Tex

ANALYSIS_EDGE = 512            # px on the long edge of the guide
SIGMA_SHADOWS = 120 / 4032     # measured scale of Shadows and Brilliance, as a fraction of the long edge
SIGMA_DEFINITION = 170 / 4032  # measured scale of Definition
GUIDE_EDGE_CODE = 0.05         # edges above this (codes / 255) stay edges in the code-domain guide
GUIDE_EDGE_DEFINITION = 0.10   # Definition lets moderate edges count as detail, so the guide is looser
DEFINITION_CAP = 0.12          # largest extra detail gain of Definition, in codes / 255 (soft limit)
GUIDE_EDGE_LOG = 0.6           # edges above this (EV) stay edges in the log-domain guide
LLF_NODES = 12
LLF_RANGE = {"SHA": 0.10, "BRL": 0.10, "DEF": 0.10}  # sigma_r of the remapping, in codes / 255
WAVELET_LEVELS = 5
WAVELET_C = (0.890, 0.200, 0.086, 0.041, 0.020)      # std of white noise per a trous level, in sigma
NOISE_CAP = 0.05               # cap of the local noise level (codes / 255)
NOISE_WINDOW = 5               # radius of the window that estimates the local noise level
CHROMA_FACTOR = 1.4            # chroma gets this much more threshold than luma

NODES = np.arange(8, 233, 32)  # local means of the model tables, in codes
# k and a (codes) of the measured model, tables of docs/development/measurements-evidence.md
TABLES = {
    ("SHA", +1): ([1.94, 1.88, 1.69, 1.16, 0.82, 0.85, 1.00, 1.00], [12.4, 35.9, 53.7, 40.3, 17.4, 6.3, 0, 0]),
    ("BRL", +1): ([1.54, 1.51, 1.46, 1.20, 0.82, 0.80, 1.19, 1.51], [9.4, 23.4, 37.1, 36.5, 23.1, 2.3, -24.1, -23.5]),
    ("BRL", -1): ([0.70, 0.72, 0.77, 0.91, 1.06, 1.05, 0.96, 0.70], [-6.3, -14.1, -19.4, -16.4, -9.1, 0.1, 9.0, 11.2]),
}

CANDIDATES = {
    "SHA": ("te", "llf", "mod"),
    "BRL": ("te", "llf", "mod"),
    "DEF": ("det", "llf"),
    "NRD": ("wav", "nlm"),
}
NAMES = {
    "te": "tone equalizer (guided filter, log luminance)",
    "llf": "local Laplacian (Aubry 2014)",
    "mod": "measured model on an edge-aware guide",
    "det": "detail layer of the edge-aware guide",
    "wav": "a trous wavelet shrinkage, local noise level",
    "nlm": "non-local means, 3x3 patch, 11x11 window",
}
# Strengths of `mod` that the first blind check judged (calibrated on the mean luminance change of all
# flat targets by the shader before the colour fix). The colour-safe shader keeps them: its neutral
# result is the same, only saturated colours stay saturated instead of running to white or black.
LOCKED_STRENGTH = {("SHA", 50): 0.22, ("SHA", 100): 0.80, ("BRL", -100): 2.76, ("BRL", -50): 1.26,
                   ("BRL", 50): 0.49, ("BRL", 100): 0.97}
# Search range of the strength per candidate (upper limit for the calibration).
STRENGTH_MAX = {"te": 4.0, "llf": 3.0, "mod": 3.0, "det": 2.5, "wav": 6.0, "nlm": 12.0}


def model_tables(slider: str, sign: int, s: float) -> tuple[np.ndarray, np.ndarray]:
    """Offsets (units of the 0..1 code range) and gains of the measured model, scaled by the strength s."""
    k, a = TABLES[(slider, sign)]
    return s * np.array(a, np.float32) / 255.0, 1.0 + s * (np.array(k, np.float32) - 1.0)


def definition_tables(s: float) -> tuple[np.ndarray, np.ndarray]:
    return np.zeros(8, np.float32), np.full(8, 1.0 + s, np.float32)


def analysis_size(width: int, height: int) -> tuple[int, int]:
    scale = min(1.0, ANALYSIS_EDGE / max(width, height))
    return max(1, round(width * scale)), max(1, round(height * scale))


@dataclass
class Result:
    rgba: np.ndarray  # (height, width, 4) uint8 sRGB
    ms: float         # GPU time of linearize, candidate and output


class Job:
    """One source image on the GPU; renders it with any candidate and strength."""

    def __init__(self, gpu: Gpu, rgba: np.ndarray):
        self.gpu = gpu
        self.height, self.width = rgba.shape[:2]
        self.src = gpu.texture(self.width, self.height, "rgba8", rgba)
        self.lin = gpu.texture(self.width, self.height, "rgba16f", None, linear=True)
        gpu.draw("app:linearize.frag", self.lin, {"u_src": self.src}, u_transfer=0)

    def close(self) -> None:
        self.gpu.free(self.src, self.lin)

    # -- guide ----------------------------------------------------------------------------------

    def guide(self, domain: int, sigma_frac: float, edge: float) -> tuple[Tex, float]:
        """Guided-filter coefficients (a, b / bscale) of the analysis image, and bscale."""
        g = self.gpu
        aw, ah = analysis_size(self.width, self.height)
        scale = (self.width / aw, self.height / ah)
        signal = g.texture(aw, ah, "rgba32f")
        g.draw("down.frag", signal, {"u_src": self.lin}, u_scale=scale, u_n=max(1, math.ceil(max(scale))), u_domain=domain)
        # Two Gaussian blurs of sigma/sqrt(2) in sequence blur like one of sigma.
        sigma = sigma_frac * max(aw, ah) / math.sqrt(2)
        radius = max(1, math.ceil(3 * sigma))
        stats = g.texture(aw, ah, "rgba32f")
        g.draw("gf_stats.frag", stats, {"u_src": signal})
        g.free(signal)
        blurred = self._blur(stats, sigma, radius)
        coef = g.texture(aw, ah, "rgba32f")
        g.draw("gf_coef.frag", coef, {"u_src": blurred}, u_eps=float(edge * edge))
        g.free(blurred)
        smooth = self._blur(coef, sigma, radius)
        bscale = 16.0 if domain == 1 else 1.0
        ab = g.texture(aw, ah, "rgba16f", None, linear=True)
        g.draw("gf_pack.frag", ab, {"u_src": smooth}, u_bscale=bscale)
        g.free(smooth)
        return ab, bscale

    def _blur(self, src: Tex, sigma: float, radius: int) -> Tex:
        """Separable Gaussian blur; frees the input and returns the result."""
        g = self.gpu
        tmp = g.texture(src.width, src.height, src.fmt)
        g.draw("blur.frag", tmp, {"u_src": src}, u_dir=(1, 0), u_radius=radius, u_sigma=float(sigma))
        out = g.texture(src.width, src.height, src.fmt)
        g.draw("blur.frag", out, {"u_src": tmp}, u_dir=(0, 1), u_radius=radius, u_sigma=float(sigma))
        g.free(src, tmp)
        return out

    # -- candidates -----------------------------------------------------------------------------

    def _target(self) -> Tex:
        return self.gpu.texture(self.width, self.height, "rgba16f")

    def tone_equalizer(self, slider: str, sign: int, s: float) -> Tex:
        ab, bscale = self.guide(1, SIGMA_SHADOWS, GUIDE_EDGE_LOG)
        out = self._target()
        self.gpu.draw("te_apply.frag", out, {"u_src": self.lin, "u_ab": ab}, u_bscale=bscale,
                      u_strength=float(sign * s), u_shape=1 if slider == "BRL" else 0)
        self.gpu.free(ab)
        return out

    def model(self, slider: str, sign: int, s: float) -> Tex:
        if slider == "DEF":
            a, k = definition_tables(s)
            ab, bscale = self.guide(0, SIGMA_DEFINITION, GUIDE_EDGE_DEFINITION)
        else:
            a, k = model_tables(slider, sign, s)
            ab, bscale = self.guide(0, SIGMA_SHADOWS, GUIDE_EDGE_CODE)
        out = self._target()
        # The app's own pass: the shader that moves into the chain runs unchanged on the benchmark images.
        self.gpu.draw("app:local.frag", out, {"u_src": self.lin, "u_ab": ab}, u_srcOrigin=(0, 0), u_srcSize=(self.width, self.height),
                      u_luma=(0.2126, 0.7152, 0.0722), u_A=a, u_K=k, u_detailCap=DEFINITION_CAP if slider == "DEF" else 0.0)
        self.gpu.free(ab)
        return out

    def local_laplacian(self, slider: str, sign: int, s: float) -> Tex:
        g = self.gpu
        a, k = definition_tables(s) if slider == "DEF" else model_tables(slider, sign, s)
        sr = LLF_RANGE[slider]
        w, h = self.width, self.height
        sizes = [(w, h)]
        while min(sizes[-1]) > 8 and len(sizes) < max(3, int(math.log2(min(w, h))) - 2):
            sizes.append(((sizes[-1][0] + 1) // 2, (sizes[-1][1] + 1) // 2))
        top = len(sizes) - 1
        signal = g.texture(w, h, "r32f")
        g.draw("signal.frag", signal, {"u_src": self.lin})
        gi = [signal]
        for level in range(1, top + 1):
            gi.append(self._pyr_down(gi[-1], sizes[level]))
        acc: list[Tex | None] = [None] * (top + 1)
        for k_index in range(LLF_NODES):
            remapped = g.texture(w, h, "r32f")
            g.draw("llf_remap.frag", remapped, {"u_src": signal}, u_g=k_index / (LLF_NODES - 1), u_sr=float(sr), u_A=a, u_K=k)
            gk = [remapped]
            for level in range(1, top + 1):
                gk.append(self._pyr_down(gk[-1], sizes[level]))
            for level in range(top + 1):
                new = g.texture(*sizes[level], "r32f")
                inputs = {"u_gi": gi[level], "u_gk": gk[level], "u_gk1": gk[min(level + 1, top)],
                          "u_acc": acc[level] or gk[level]}
                g.draw("llf_accum.frag", new, inputs, u_k=k_index, u_n=LLF_NODES, u_top=int(level == top),
                       u_first=int(k_index == 0))
                g.free(acc[level])
                acc[level] = new
            g.free(*gk)
        g.free(*gi)
        result = acc[top]
        for level in range(top - 1, -1, -1):
            new = g.texture(*sizes[level], "r32f")
            g.draw("llf_collapse.frag", new, {"u_lap": acc[level], "u_coarse": result})
            g.free(acc[level], result)
            result = new
        out = self._target()
        g.draw("luma_apply.frag", out, {"u_src": self.lin, "u_luma": result})
        g.free(result)
        return out

    def _pyr_down(self, src: Tex, size: tuple[int, int]) -> Tex:
        out = self.gpu.texture(*size, "r32f")
        self.gpu.draw("pyr_down.frag", out, {"u_src": src})
        return out

    def _noise_level(self, s0: Tex, s1: Tex) -> Tex:
        """Local noise level per channel from the finest wavelet level."""
        g = self.gpu
        diff = g.texture(s0.width, s0.height, "rgba32f")
        g.draw("nr_absdiff.frag", diff, {"u_a": s0, "u_b": s1})
        tmp = g.texture(s0.width, s0.height, "rgba32f")
        g.draw("nr_box.frag", tmp, {"u_src": diff}, u_dir=(1, 0), u_radius=NOISE_WINDOW, u_final=0, u_cap=NOISE_CAP)
        sigma = g.texture(s0.width, s0.height, "rgba32f")
        g.draw("nr_box.frag", sigma, {"u_src": tmp}, u_dir=(0, 1), u_radius=NOISE_WINDOW, u_final=1, u_cap=NOISE_CAP)
        g.free(diff, tmp)
        return sigma

    def _smooth(self, src: Tex, step: int) -> Tex:
        g = self.gpu
        tmp = g.texture(src.width, src.height, "rgba32f")
        g.draw("nr_blur.frag", tmp, {"u_src": src}, u_dir=(1, 0), u_step=step)
        out = g.texture(src.width, src.height, "rgba32f")
        g.draw("nr_blur.frag", out, {"u_src": tmp}, u_dir=(0, 1), u_step=step)
        g.free(tmp)
        return out

    def wavelet(self, s: float) -> Tex:
        g = self.gpu
        level = g.texture(self.width, self.height, "rgba32f")
        g.draw("nr_prep.frag", level, {"u_src": self.lin})
        nxt = self._smooth(level, 1)
        sigma = self._noise_level(level, nxt)
        acc = None
        k = (float(s), float(s * CHROMA_FACTOR), float(s * CHROMA_FACTOR))
        for i in range(WAVELET_LEVELS):
            new = g.texture(self.width, self.height, "rgba32f")
            g.draw("nr_shrink.frag", new, {"u_a": level, "u_b": nxt, "u_acc": acc or level, "u_sigma": sigma},
                   u_k=k, u_c=WAVELET_C[i], u_first=int(i == 0))
            g.free(level, acc)
            acc, level = new, nxt
            if i + 1 < WAVELET_LEVELS:
                nxt = self._smooth(level, 2 ** (i + 1))
        g.free(sigma)
        out = self._target()
        g.draw("nr_final.frag", out, {"u_a": level, "u_acc": acc}, u_add=1)
        g.free(level, acc)
        return out

    def nlm(self, s: float) -> Tex:
        g = self.gpu
        s0 = g.texture(self.width, self.height, "rgba32f")
        g.draw("nr_prep.frag", s0, {"u_src": self.lin})
        s1 = self._smooth(s0, 1)
        sigma = self._noise_level(s0, s1)
        g.free(s1)
        filtered = g.texture(self.width, self.height, "rgba32f")
        g.draw("nlm.frag", filtered, {"u_src": s0, "u_sigma": sigma},
               u_h=(float(s), float(s * CHROMA_FACTOR), float(s * CHROMA_FACTOR)), u_patch=1, u_search=5)
        g.free(s0, sigma)
        out = self._target()
        g.draw("nr_final.frag", out, {"u_a": filtered, "u_acc": filtered}, u_add=0)
        g.free(filtered)
        return out

    # -- the whole chain ------------------------------------------------------------------------

    def render(self, candidate: str, slider: str, sign: int, s: float) -> Result:
        """Candidate with strength s (sign: the side of a bipolar slider), then the app's output pass."""
        g = self.gpu
        g.finish()
        start = time.perf_counter()
        if candidate == "te":
            lin = self.tone_equalizer(slider, sign, s)
        elif candidate in ("mod", "det"):
            lin = self.model(slider, sign, s)
        elif candidate == "llf":
            lin = self.local_laplacian(slider, sign, s)
        elif candidate == "wav":
            lin = self.wavelet(s)
        elif candidate == "nlm":
            lin = self.nlm(s)
        else:
            raise ValueError(f"unknown candidate {candidate}")
        out = g.texture(self.width, self.height, "rgba8")
        g.draw("app:output.frag", out, {"u_src": lin}, u_transfer=0, u_luma=(0.2126, 0.7152, 0.0722),
               u_origin=(0, 0), u_ditherAmount=0.0)
        g.finish()
        ms = (time.perf_counter() - start) * 1000
        g.free(lin)
        rgba = g.read(out)
        g.free(out)
        return Result(rgba, ms)
