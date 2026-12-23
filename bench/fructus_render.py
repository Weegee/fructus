# SPDX-License-Identifier: GPL-3.0-or-later
"""Runs the shader files of core/render on Linux through EGL and Mesa, without a display.

The pass order comes from chain.json, the same file the app reads. Images are numpy arrays
of shape (height, width, 4); row 0 is the top row.
"""

from __future__ import annotations

import ctypes
import json
import math
import os
from dataclasses import dataclass, field, replace
from pathlib import Path

os.environ.setdefault("PYOPENGL_PLATFORM", "egl")

import numpy as np  # noqa: E402
from OpenGL import EGL  # noqa: E402
from OpenGL import GLES3 as gl  # noqa: E402

import filtermap  # noqa: E402
import slidermap  # noqa: E402

SHADER_DIR = Path(__file__).resolve().parent.parent / "core" / "render" / "src" / "main" / "assets" / "shader"
EGL_PLATFORM_SURFACELESS_MESA = 0x31DD
EGL_OPENGL_ES3_BIT = 0x40
# Luminance weights of the working primaries (those of the source).
LUMA = {"srgb": (0.2126, 0.7152, 0.0722), "p3": (0.2290, 0.6917, 0.0793)}


class RenderError(Exception):
    pass


# Taps of the Lanczos-3 kernel before and after the sample position (geometry.frag reads 6 per axis).
KERNEL_BEFORE = 2
KERNEL_AFTER = 3


@dataclass(frozen=True)
class Geometry:
    """Quarter turns clockwise, a horizontal mirror, straightening by an angle, then a crop.

    The same maths as Geometry.kt. Without an angle every output texel is one source texel (exact).
    With an angle (degrees, clockwise, y down) the upright image is turned about its centre and
    geometry.frag resamples it with Lanczos-3; the crop may poke out of the image, the edge is clamped.
    """

    quarter_turns: int = 0
    mirror: bool = False
    crop: tuple[int, int, int, int] | None = None  # left, top, width, height
    angle: float = 0.0

    @property
    def is_straight(self) -> bool:
        return self.angle != 0.0

    @property
    def cos_sin(self) -> tuple[float, float]:
        radians = self.angle * math.pi / 180
        return math.cos(radians), math.sin(radians)

    def upright_size(self, width: int, height: int) -> tuple[int, int]:
        return (height, width) if self.quarter_turns % 2 else (width, height)

    def output_size(self, width: int, height: int) -> tuple[int, int]:
        if self.crop is not None:
            return self.crop[2], self.crop[3]
        return self.upright_size(width, height)

    def source_texel(self, width: int, height: int, x: int, y: int) -> tuple[int, int]:
        """Maps a texel of the output to the source texel it shows (without an angle)."""
        uw, _ = self.upright_size(width, height)
        if self.crop is not None:
            x, y = x + self.crop[0], y + self.crop[1]
        if self.mirror:
            x = uw - 1 - x
        k = self.quarter_turns % 4
        if k == 1:
            return y, height - 1 - x
        if k == 2:
            return width - 1 - x, height - 1 - y
        if k == 3:
            return width - 1 - y, x
        return x, y

    def affine(self, width: int, height: int) -> tuple[tuple[int, int], tuple[int, int], tuple[int, int]]:
        """Offset, x axis and y axis of the integer map from output to source texels."""
        o = self.source_texel(width, height, 0, 0)
        px = self.source_texel(width, height, 1, 0)
        py = self.source_texel(width, height, 0, 1)
        return o, (px[0] - o[0], px[1] - o[1]), (py[0] - o[0], py[1] - o[1])

    def upright_affine(self, width: int, height: int) -> tuple[tuple[int, int], tuple[int, int], tuple[int, int]]:
        """The same map from texels of the upright image, without crop and angle."""
        return Geometry(self.quarter_turns, self.mirror).affine(width, height)

    def upright_sample(self, width: int, height: int, x: int, y: int) -> tuple[float, float]:
        """The upright point (texel centres at whole numbers) that output texel (x, y) samples, clamped."""
        uw, uh = self.upright_size(width, height)
        left, top = (self.crop[0], self.crop[1]) if self.crop is not None else (0, 0)
        c, s = self.cos_sin
        vx, vy = left + x + 0.5 - uw / 2, top + y + 0.5 - uh / 2
        px = c * vx + s * vy + uw / 2 - 0.5
        py = -s * vx + c * vy + uh / 2 - 0.5
        return min(max(px, 0.0), uw - 1.0), min(max(py, 0.0), uh - 1.0)

    def _to_source(self, width: int, height: int, p: tuple[float, float]) -> tuple[float, float]:
        o, ax, ay = self.upright_affine(width, height)
        return o[0] + p[0] * ax[0] + p[1] * ay[0], o[1] + p[0] * ax[1] + p[1] * ay[1]

    def source_position(self, width: int, height: int, x: int, y: int) -> tuple[float, float]:
        """The source position (texel centres at whole numbers) that output texel (x, y) samples."""
        return self._to_source(width, height, self.upright_sample(width, height, x, y))

    def source_region(self, width: int, height: int, tx: int, ty: int, tw: int, th: int, extra: int = 0) -> tuple[int, int, int, int]:
        """Left, top, width and height of the source rectangle that the tile reads, with kernel taps and `extra`
        texels more on every side for passes that run before the geometry (they see the real image edge, not the
        clamped position the geometry samples at, so the margin counts from there)."""
        if not self.is_straight:
            corners = [self.source_texel(width, height, x, y) for x in (tx, tx + tw - 1) for y in (ty, ty + th - 1)]
            x0, y0 = min(c[0] for c in corners), min(c[1] for c in corners)
            return x0, y0, max(c[0] for c in corners) - x0 + 1, max(c[1] for c in corners) - y0 + 1
        up = [self.upright_sample(width, height, x, y) for x in (tx, tx + tw - 1) for y in (ty, ty + th - 1)]
        box = [self._to_source(width, height, (ux, uy))
               for ux in (min(p[0] for p in up), max(p[0] for p in up))
               for uy in (min(p[1] for p in up), max(p[1] for p in up))]
        # One more texel than the taps need, against rounding on the GPU.
        x0 = max(0, math.floor(min(p[0] for p in box)) - KERNEL_BEFORE - 1 - extra)
        y0 = max(0, math.floor(min(p[1] for p in box)) - KERNEL_BEFORE - 1 - extra)
        x1 = min(width - 1, math.floor(max(p[0] for p in box)) + KERNEL_AFTER + 1 + extra)
        y1 = min(height - 1, math.floor(max(p[1] for p in box)) + KERNEL_AFTER + 1 + extra)
        return x0, y0, x1 - x0 + 1, y1 - y0 + 1


@dataclass(frozen=True)
class Params:
    sliders: dict = field(default_factory=dict)  # slidermap.KEYS to whole values; missing means 0
    primaries: str = "srgb"  # primaries of the working space, "srgb" or "p3"
    geometry: Geometry = field(default_factory=Geometry)
    transfer: int = 0  # 0: sRGB curve, 1: linear
    dither: float = 1.0
    filter: tuple[str, float] | None = None  # step 10: key of a look or of the body filter and its strength 0..100

    @staticmethod
    def from_json(data: dict) -> "Params":
        g = data.get("geometry", {})
        crop = g.get("crop")
        return Params(
            sliders=dict(data.get("sliders", {})),
            primaries=data.get("primaries", "srgb"),
            geometry=Geometry(int(g.get("quarterTurns", 0)), bool(g.get("mirror", False)),
                              tuple(crop) if crop else None, float(g.get("angle", 0.0))),
            filter=(data["filter"]["key"], float(data["filter"].get("strength", 100))) if data.get("filter") else None,
        )


def tiles(width: int, height: int, size: int) -> list[tuple[int, int, int, int]]:
    """Splits the output into tiles of at most size x size, row by row."""
    return [(x, y, min(size, width - x), min(size, height - y))
            for y in range(0, height, size) for x in range(0, width, size)]


class Renderer:
    """One EGL context with the compiled passes of chain.json."""

    def __init__(self, shader_dir: Path = SHADER_DIR):
        self._init_egl()
        chain = json.loads((shader_dir / "chain.json").read_text(encoding="utf-8"))
        vertex = (shader_dir / chain["vertex"]).read_text(encoding="utf-8")
        self.defs = chain["passes"]
        self.analysis = chain["analysis"]
        compiled: dict[str, int] = {}
        every = self.defs + self.analysis["passes"] + [{"fragment": self.analysis["accumulate"], "name": "accumulate"}]
        for p in every:  # passes that share a fragment share one program
            if p["fragment"] not in compiled:
                compiled[p["fragment"]] = self._program(vertex, (shader_dir / p["fragment"]).read_text(encoding="utf-8"), p["fragment"])
        self.passes = [(p["name"], compiled[p["fragment"]]) for p in self.defs + self.analysis["passes"]]
        self.accumulate = compiled[self.analysis["accumulate"]]
        self.vao = gl.glGenVertexArrays(1)
        self.fbo = gl.glGenFramebuffers(1)
        # Debug hook: called with (name, float32 RGBA array) after every pass of the analysis ("an:") and of
        # the tile chain ("t:"), to find where two drivers first differ.
        self.trace = None

    def _init_egl(self) -> None:
        from OpenGL.EGL.EXT.platform_base import eglGetPlatformDisplayEXT
        dpy = eglGetPlatformDisplayEXT(EGL_PLATFORM_SURFACELESS_MESA, None, None)
        major, minor = EGL.EGLint(), EGL.EGLint()
        if not dpy or not EGL.eglInitialize(dpy, ctypes.pointer(major), ctypes.pointer(minor)):
            raise RenderError("EGL could not open the Mesa surfaceless display; install Mesa with EGL")
        EGL.eglBindAPI(EGL.EGL_OPENGL_ES_API)
        attrs = (EGL.EGLint * 5)(EGL.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL.EGL_SURFACE_TYPE, EGL.EGL_PBUFFER_BIT, EGL.EGL_NONE)
        config, count = EGL.EGLConfig(), EGL.EGLint()
        if not EGL.eglChooseConfig(dpy, attrs, ctypes.pointer(config), 1, ctypes.pointer(count)) or count.value < 1:
            raise RenderError("EGL offers no OpenGL ES 3 configuration")
        ctx = EGL.eglCreateContext(dpy, config, EGL.EGL_NO_CONTEXT,
                                   (EGL.EGLint * 3)(EGL.EGL_CONTEXT_CLIENT_VERSION, 3, EGL.EGL_NONE))
        if ctx == EGL.EGL_NO_CONTEXT or not EGL.eglMakeCurrent(dpy, EGL.EGL_NO_SURFACE, EGL.EGL_NO_SURFACE, ctx):
            raise RenderError("EGL could not create an OpenGL ES 3 context without a surface")
        self.display, self.context = dpy, ctx
        self.renderer_name = _gl_string(gl.GL_RENDERER)
        self.version = _gl_string(gl.GL_VERSION)

    @staticmethod
    def _program(vertex: str, fragment: str, name: str) -> int:
        def compile_shader(kind: int, source: str) -> int:
            shader = gl.glCreateShader(kind)
            gl.glShaderSource(shader, source)
            gl.glCompileShader(shader)
            if not gl.glGetShaderiv(shader, gl.GL_COMPILE_STATUS):
                raise RenderError(f"{name}: {gl.glGetShaderInfoLog(shader).decode(errors='replace')}")
            return shader
        program = gl.glCreateProgram()
        gl.glAttachShader(program, compile_shader(gl.GL_VERTEX_SHADER, vertex))
        gl.glAttachShader(program, compile_shader(gl.GL_FRAGMENT_SHADER, fragment))
        gl.glLinkProgram(program)
        if not gl.glGetProgramiv(program, gl.GL_LINK_STATUS):
            raise RenderError(f"{name}: {gl.glGetProgramInfoLog(program).decode(errors='replace')}")
        return program

    @staticmethod
    def _texture(width: int, height: int, internal: int, fmt: int, kind: int, data) -> int:
        tex = gl.glGenTextures(1)
        gl.glBindTexture(gl.GL_TEXTURE_2D, tex)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_MIN_FILTER, gl.GL_NEAREST)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_MAG_FILTER, gl.GL_NEAREST)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_WRAP_S, gl.GL_CLAMP_TO_EDGE)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_WRAP_T, gl.GL_CLAMP_TO_EDGE)
        gl.glPixelStorei(gl.GL_UNPACK_ALIGNMENT, 1)
        gl.glTexImage2D(gl.GL_TEXTURE_2D, 0, internal, width, height, 0, fmt, kind, data)
        return tex

    def _draw(self, program: int, inputs: list[tuple[str, int]], width: int, height: int, target: int, uniforms: dict) -> None:
        gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.fbo)
        gl.glFramebufferTexture2D(gl.GL_FRAMEBUFFER, gl.GL_COLOR_ATTACHMENT0, gl.GL_TEXTURE_2D, target, 0)
        if gl.glCheckFramebufferStatus(gl.GL_FRAMEBUFFER) != gl.GL_FRAMEBUFFER_COMPLETE:
            raise RenderError("the render target is incomplete; RGBA16F targets need EXT_color_buffer_half_float")
        gl.glViewport(0, 0, width, height)
        gl.glUseProgram(program)
        for unit, (name, tex) in enumerate(inputs):
            gl.glActiveTexture(gl.GL_TEXTURE0 + unit)
            gl.glBindTexture(gl.GL_TEXTURE_2D, tex)
            loc = gl.glGetUniformLocation(program, name)
            if loc >= 0:
                gl.glUniform1i(loc, unit)
        for key, value in uniforms.items():
            loc = gl.glGetUniformLocation(program, key)
            if loc < 0:
                continue
            if isinstance(value, np.ndarray) and value.ndim == 1 and len(value) > 3:  # a uniform array (u_A, u_K)
                gl.glUniform1fv(loc, len(value), np.ascontiguousarray(value, np.float32))
            elif isinstance(value, np.ndarray) and value.ndim == 2:
                table = np.ascontiguousarray(value, np.float32)
                if table.shape == (3, 3):
                    gl.glUniformMatrix3fv(loc, 1, gl.GL_TRUE, table)  # row-major in the array
                else:
                    gl.glUniform4fv(loc, table.shape[0], table)
            elif isinstance(value, float):
                gl.glUniform1f(loc, value)
            elif isinstance(value, int):
                gl.glUniform1i(loc, value)
            elif len(value) == 2 and isinstance(value[0], float):
                gl.glUniform2f(loc, *value)
            elif len(value) == 2:
                gl.glUniform2i(loc, *value)
            else:
                gl.glUniform3f(loc, *value)
        gl.glBindVertexArray(self.vao)
        gl.glDrawArrays(gl.GL_TRIANGLES, 0, 3)

    def render(self, source: np.ndarray, params: Params, tile: int | None = None) -> tuple[np.ndarray, np.ndarray]:
        """Returns the linear result before step 15 (float32) and the 8-bit output (uint8)."""
        height, width = source.shape[:2]
        ow, oh = params.geometry.output_size(width, height)
        spatial = slidermap.spatial(params.sliders, (ow, oh))
        local = slidermap.local(params.sliders, (width, height))
        key, strength = params.filter or (None, 0.0)
        flt = filtermap.uniforms(key, strength, (width, height), local["analysis"])
        # The filter (step 10) runs before the geometry: its margin adds to that of Noise Reduction, its groups
        # join those of the local sliders.
        local = {**local, "preMargin": local["preMargin"] + flt["margin"], "groups": {**local["groups"], **flt["groups"]}}
        linear = np.zeros((oh, ow, 4), np.float32)
        out = np.zeros((oh, ow, 4), np.uint8)
        common = {
            "u_transfer": params.transfer, **slidermap.uniforms(params.sliders, params.primaries),
            "u_luma": LUMA[params.primaries], "u_ditherAmount": float(params.dither), "u_k": local["u_k"],
            "u_srcSize": local["u_srcSize"],
            **{k: v for k, v in spatial.items() if k.startswith("u_")},
        }
        active = {name for name in slidermap.SPATIAL_KEYS if spatial[name]} | {n for n in slidermap.LOCAL_STAGES if local[n]}
        active |= {n for n in ("look", "gym") if flt[n]}
        if active & {"definition", "gym"}:
            active.add("detail")  # the analysis image after the local and tone passes, for the guides of both
        guides = self._analysis(source, local, common, active) if active & {"local", "definition", "gym"} else {}
        try:
            for tx, ty, tw, th in tiles(ow, oh, tile or max(ow, oh)):
                lin_tile, out_tile = self._render_tile(source, params, spatial, local, common, active, guides, tx, ty, tw, th)
                linear[ty:ty + th, tx:tx + tw] = lin_tile
                out[ty:ty + th, tx:tx + tw] = out_tile
        finally:
            if guides:
                gl.glDeleteTextures(len(guides), np.array(list(guides.values()), np.uint32))
        return linear, out

    # -- the analysis: the guides of the local sliders, from the whole source at a fixed size ----

    @staticmethod
    def _uniforms_of(p: dict, common: dict, local: dict) -> dict:
        """The common uniforms, then those of the pass's group, then its own numbers."""
        group = local["groups"].get(p.get("group"), {})
        extra = {"u_dir": tuple(p["dir"])} if "dir" in p else {}
        return {**common, **group, **p.get("uniforms", {}), **extra}

    @staticmethod
    def _resolve(run: list[dict], preset: set[str]) -> list[dict]:
        """For every pass of `run` the texture each sampler reads: a name, with u_src defaulting to the pass before.

        An entry given as a list names alternatives; the first one that exists at that point is used."""
        reads, seen, previous = [], set(preset), "source"
        for p in run:
            r = {"u_src": None, **p.get("inputs", {})}
            for sampler, v in r.items():
                if isinstance(v, list):
                    r[sampler] = next(n for n in v if n in seen)
            reads.append({sampler: (previous if v is None else v) for sampler, v in r.items()})
            seen.add(p["name"])
            previous = p["name"]
        return reads

    def _run_chain(self, run: list[dict], textures: dict[str, int], keep: set[str], size: tuple[int, int],
                   uniforms_for) -> None:
        """Runs passes that all work on textures of `size`; frees every texture after its last read except `keep`."""
        programs = dict(self.passes)
        reads = self._resolve(run, set(textures))
        last: dict[str, int] = {}
        for i, r in enumerate(reads):
            for name in r.values():
                last[name] = i
        for i, (p, r) in enumerate(zip(run, reads)):
            f32 = p.get("format") == "f32"
            target = self._texture(*size, gl.GL_RGBA32F if f32 else gl.GL_RGBA16F, gl.GL_RGBA, gl.GL_FLOAT if f32 else gl.GL_HALF_FLOAT,
                                   None)
            self._draw(programs[p["name"]], [(s, textures[n]) for s, n in r.items()], *size, target, uniforms_for(p))
            if self.trace:
                self.trace("an:" + p["name"], _read(*size, gl.GL_FLOAT, np.float32))
            textures[p["name"]] = target
            for name in [n for n, at in last.items() if at == i and n in textures and n not in keep and n != p["name"]]:
                gl.glDeleteTextures(1, np.array([textures.pop(name)], np.uint32))
            if p["name"] not in last and p["name"] not in keep:  # nobody reads it
                gl.glDeleteTextures(1, np.array([textures.pop(p["name"])], np.uint32))

    def with_filter_values(self, source: np.ndarray, params: Params) -> Params:
        """`params` with the sliders the app's editor adds for the filter: those the filter computes for `source`,
        which is measured without any edit, scaled by its strength. Unchanged for a filter without a model."""
        key, strength = params.filter or (None, 0.0)
        model = filtermap.model(key)
        if model is None or strength <= 0:
            return params
        import automap
        bare = lambda sliders: self.measure(source, Params(sliders=sliders, primaries=params.primaries,  # noqa: E731
                                                           transfer=params.transfer))
        values, _ = automap.filter_values(bare, params.primaries, model)
        return replace(params, sliders=filtermap.effective(params.sliders, values, int(strength)))

    def measure(self, source: np.ndarray, params: Params) -> np.ndarray:
        """The measure image of Auto: the analysis image after the local and tone passes (texture `an_tone`).

        Float32 of shape (height, width, 4) at the analysis size, linear in the primaries of the source; row 0 is
        the top row. Only the sliders of steps 4, 6 and 8 act on it; the geometry and the spatial sliders do not."""
        height, width = source.shape[:2]
        local = slidermap.local(params.sliders, (width, height))
        common = {
            "u_transfer": params.transfer, **slidermap.uniforms(params.sliders, params.primaries),
            "u_luma": LUMA[params.primaries], "u_ditherAmount": float(params.dither), "u_k": local["u_k"],
            "u_srcSize": local["u_srcSize"],
        }
        active = {"detail"} | ({"local"} if local["local"] else set())
        kept = self._analysis(source, local, common, active, extra={"an_tone"})
        aw, ah = local["analysis"]
        try:
            gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.fbo)
            gl.glFramebufferTexture2D(gl.GL_FRAMEBUFFER, gl.GL_COLOR_ATTACHMENT0, gl.GL_TEXTURE_2D, kept["an_tone"], 0)
            image = _read(aw, ah, gl.GL_FLOAT, np.float32)
        finally:
            gl.glDeleteTextures(len(kept), np.array(list(kept.values()), np.uint32))
        return image

    def _analysis(self, source: np.ndarray, local: dict, common: dict, active: set[str],
                  extra: set[str] = frozenset()) -> dict[str, int]:
        """The guide textures: the source goes through the first passes in chunks, is averaged to the analysis size,
        and the analysis passes of chain.json turn that into guide_local and guide_definition. The passes named
        in `extra` are kept and returned as well."""
        height, width = source.shape[:2]
        aw, ah = local["analysis"]
        chunk = int(self.analysis["chunk"])
        programs = dict(self.passes)
        first = [p for p in self.defs if p["name"] in self.analysis["chunkPasses"]]
        acc = self._texture(aw, ah, gl.GL_RGBA32F, gl.GL_RGBA, gl.GL_FLOAT, np.zeros((ah, aw, 4), np.float32))
        for y0 in range(0, height, chunk):
            for x0 in range(0, width, chunk):
                part = np.ascontiguousarray(source[y0:y0 + chunk, x0:x0 + chunk])
                cw, ch = part.shape[1], part.shape[0]
                textures = {"source": self._upload_source(part)}
                self._run_chain(first, textures, {first[-1]["name"]}, (cw, ch),
                                lambda p: self._uniforms_of(p, common, local) | {"u_srcOrigin": (x0, y0)})
                result = textures.pop(first[-1]["name"])
                nxt = self._texture(aw, ah, gl.GL_RGBA32F, gl.GL_RGBA, gl.GL_FLOAT, None)
                self._draw(self.accumulate, [("u_src", result), ("u_acc", acc)], aw, ah, nxt,
                           {"u_chunk": (x0, y0), "u_srcSize": (width, height)})
                if self.trace:
                    self.trace(f"an:acc_{x0}_{y0}", _read(aw, ah, gl.GL_FLOAT, np.float32))
                gl.glDeleteTextures(2, np.array([result, acc], np.uint32))
                gl.glDeleteTextures(len(textures), np.array(list(textures.values()), np.uint32))
                acc = nxt
        run = [p for p in self.analysis["passes"] if _runs(p, active)]
        textures = {"analysis": acc}
        keep = {"guide_local", "guide_definition", "guide_gym"} | set(extra)
        self._run_chain(run, textures, keep, (aw, ah),
                        lambda p: self._uniforms_of(p, common, local) | {"u_srcOrigin": (0, 0), "u_srcSize": (aw, ah)})
        guides = {n: t for n, t in textures.items() if n in keep}
        rest = [t for n, t in textures.items() if n not in keep]
        if rest:
            gl.glDeleteTextures(len(rest), np.array(rest, np.uint32))
        return guides

    def _upload_source(self, region: np.ndarray) -> int:
        h, w = region.shape[:2]
        if region.dtype == np.uint8:
            return self._texture(w, h, gl.GL_RGBA8, gl.GL_RGBA, gl.GL_UNSIGNED_BYTE, region)
        return self._texture(w, h, gl.GL_RGBA16F, gl.GL_RGBA, gl.GL_FLOAT, region.astype(np.float32))

    def _render_tile(self, source: np.ndarray, params: Params, spatial: dict, local: dict, common: dict, active: set[str],
                     guides: dict[str, int], tx: int, ty: int, tw: int, th: int):
        """Renders the tile (tx, ty, tw, th) of the output; the sharpness passes see a margin around it, and the
        noise passes (before the geometry) a larger one."""
        height, width = source.shape[:2]
        ow, oh = params.geometry.output_size(width, height)
        m = spatial["margin"]
        # The area drawn: the tile and its margin, cut at the image edge. Everything after the geometry
        # pass works on this area, and the result is cut back to the tile. The passes before the geometry
        # work on the source for a still larger area (the margin of the noise passes).
        ex, ey = max(0, tx - m), max(0, ty - m)
        ew, eh = min(ow, tx + tw + m) - ex, min(oh, ty + th + m) - ey
        bm = m + local["preMargin"]
        bx, by = max(0, tx - bm), max(0, ty - bm)
        bw, bh = min(ow, tx + tw + bm) - bx, min(oh, ty + th + bm) - by
        geo = params.geometry
        sx0, sy0, sw, sh = geo.source_region(width, height, bx, by, bw, bh, local["preMargin"])
        src = self._upload_source(np.ascontiguousarray(source[sy0:sy0 + sh, sx0:sx0 + sw]))
        # With an angle the offset and axes are those of the upright image (see geometry.frag).
        first, axis_x, axis_y = geo.upright_affine(width, height) if geo.is_straight else geo.affine(width, height)
        mapped = first if geo.is_straight else geo.source_texel(width, height, ex, ey)
        uw, uh = geo.upright_size(width, height)
        left, top = (geo.crop[0], geo.crop[1]) if geo.crop is not None else (0, 0)
        rel = (0, 0) if geo.is_straight else (sx0, sy0)
        uniforms = {
            **common,
            "u_straight": int(geo.is_straight), "u_rot": tuple(float(v) for v in geo.cos_sin),
            "u_shift": (float(left + 0.5 - uw / 2), float(top + 0.5 - uh / 2)),
            "u_centre": (float(uw / 2 - 0.5), float(uh / 2 - 0.5)), "u_max": (float(uw - 1), float(uh - 1)),
            "u_region": (sx0, sy0) if geo.is_straight else (0, 0),  # see geometry.frag
            "u_offset": (mapped[0] - rel[0], mapped[1] - rel[1]), "u_axisX": axis_x, "u_axisY": axis_y,
            "u_origin": (ex, ey), "u_srcOrigin": (sx0, sy0),
        }
        run = [p for p in self.defs if _runs(p, active)]
        reads = self._resolve(run, {"source", *guides})
        wanted: dict[str, int] = {}  # texture name -> index of the last pass that reads it
        for i, r in enumerate(reads):
            for name in r.values():
                wanted[name] = i
        programs = dict(self.passes)
        textures = {"source": src, **guides}
        cw, ch = sw, sh
        linear = None
        for i, (p, r) in enumerate(zip(run, reads)):
            name = p["name"]
            if name == "geometry":
                cw, ch = ew, eh
            if name == "output":
                gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.fbo)  # still holds the result before step 15
                linear = _read(cw, ch, gl.GL_FLOAT, np.float32, (tx - ex, ty - ey, tw, th))
                target = self._texture(cw, ch, gl.GL_RGBA8, gl.GL_RGBA, gl.GL_UNSIGNED_BYTE, None)
            else:
                target = self._texture(cw, ch, gl.GL_RGBA16F, gl.GL_RGBA, gl.GL_HALF_FLOAT, None)
            inputs = [(sampler, textures[n]) for sampler, n in r.items()]
            self._draw(programs[name], inputs, cw, ch, target, self._uniforms_of(p, uniforms, local))
            if self.trace and name != "output":
                self.trace("t:" + name, _read(cw, ch, gl.GL_FLOAT, np.float32))
            textures[name] = target
            for done in [n for n, last in wanted.items() if last == i and n in textures and n not in guides]:
                gl.glDeleteTextures(1, np.array([textures.pop(done)], np.uint32))
        out = _read(cw, ch, gl.GL_UNSIGNED_BYTE, np.uint8, (tx - ex, ty - ey, tw, th))
        gl.glDeleteTextures(len(textures) - len(guides), np.array([t for n, t in textures.items() if n not in guides], np.uint32))
        return linear, out


def _runs(p: dict, active: set[str]) -> bool:
    """Whether a pass of chain.json runs: it names no stage, or all the stages it names are set."""
    when = p.get("when")
    return when is None or set([when] if isinstance(when, str) else when) <= active


def _read(width: int, height: int, kind: int, dtype, rect: tuple[int, int, int, int] | None = None) -> np.ndarray:
    """Reads the attached target, or the part (x, y, w, h) of it; row 0 of the array is row 0 of the texture."""
    x, y, w, h = rect or (0, 0, width, height)
    gl.glPixelStorei(gl.GL_PACK_ALIGNMENT, 1)
    data = np.zeros((h, w, 4), dtype)
    gl.glReadPixels(x, y, w, h, gl.GL_RGBA, kind, data)
    return data


def _gl_string(name: int) -> str:
    value = gl.glGetString(name)
    try:
        return ctypes.string_at(value).decode(errors="replace") if not isinstance(value, bytes) else value.decode(errors="replace")
    except TypeError:
        return bytes(value).decode(errors="replace")


def f16_ulp_distance(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Distance in steps of 16-bit floating point between two arrays."""
    def ordered(x: np.ndarray) -> np.ndarray:
        bits = x.astype(np.float16).view(np.uint16).astype(np.int32)
        return np.where(bits & 0x8000, 0x8000 - bits, bits)
    return np.abs(ordered(a) - ordered(b))
