# SPDX-License-Identifier: GPL-3.0-or-later
"""A small multi-texture shader runner on EGL and Mesa for the candidate shaders.

It reuses the EGL setup and the shader compiler of fructus_render.py (not edited here) and adds what the
candidates need and the render chain does not: several input textures per pass, uniform arrays and 32-bit
float targets. Images are numpy arrays of shape (height, width, channels); row 0 is the top row.
"""

from __future__ import annotations

import ctypes
from dataclasses import dataclass
from pathlib import Path

import numpy as np
from OpenGL import GLES3 as gl

import fructus_render as fr

KANDIDATEN_DIR = Path(__file__).resolve().parent.parent / "kandidaten"

# name: (internal format, format, upload type, numpy dtype of a read, channels)
FORMATS = {
    "rgba8": (gl.GL_RGBA8, gl.GL_RGBA, gl.GL_UNSIGNED_BYTE, np.uint8, 4),
    "rgba16f": (gl.GL_RGBA16F, gl.GL_RGBA, gl.GL_FLOAT, np.float32, 4),
    "rgba32f": (gl.GL_RGBA32F, gl.GL_RGBA, gl.GL_FLOAT, np.float32, 4),
    "r32f": (gl.GL_R32F, gl.GL_RED, gl.GL_FLOAT, np.float32, 1),
}


@dataclass(frozen=True)
class Tex:
    id: int
    width: int
    height: int
    fmt: str


class Gpu:
    """One EGL context, a cache of compiled programs and the draw helper."""

    def __init__(self) -> None:
        fr.Renderer._init_egl(self)  # sets display, context, renderer_name and version
        extensions = fr._gl_string(gl.GL_EXTENSIONS)
        if "EXT_color_buffer_float" not in extensions:
            raise fr.RenderError("the GPU lacks EXT_color_buffer_float; the candidates need 32-bit float targets")
        self.vertex = (fr.SHADER_DIR / "fullscreen.vert").read_text(encoding="utf-8")
        self.vao = gl.glGenVertexArrays(1)
        self.fbo = gl.glGenFramebuffers(1)
        self._programs: dict[str, int] = {}
        self.draws = 0

    def program(self, name: str) -> int:
        """Compiles a fragment shader: a file of bench/kandidaten/, or `app:` plus a file of the app's shaders."""
        if name not in self._programs:
            path = fr.SHADER_DIR / name[4:] if name.startswith("app:") else KANDIDATEN_DIR / name
            self._programs[name] = fr.Renderer._program(self.vertex, path.read_text(encoding="utf-8"), name)
        return self._programs[name]

    def texture(self, width: int, height: int, fmt: str, data: np.ndarray | None = None, linear: bool = False) -> Tex:
        internal, form, kind, _, channels = FORMATS[fmt]
        tex = gl.glGenTextures(1)
        gl.glBindTexture(gl.GL_TEXTURE_2D, tex)
        filt = gl.GL_LINEAR if linear else gl.GL_NEAREST
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_MIN_FILTER, filt)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_MAG_FILTER, filt)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_WRAP_S, gl.GL_CLAMP_TO_EDGE)
        gl.glTexParameteri(gl.GL_TEXTURE_2D, gl.GL_TEXTURE_WRAP_T, gl.GL_CLAMP_TO_EDGE)
        gl.glPixelStorei(gl.GL_UNPACK_ALIGNMENT, 1)
        if data is not None:
            data = np.ascontiguousarray(data)
            assert data.shape == (height, width, channels) or (channels == 1 and data.shape == (height, width))
        gl.glTexImage2D(gl.GL_TEXTURE_2D, 0, internal, width, height, 0, form, kind, data)
        return Tex(int(tex), width, height, fmt)

    def free(self, *textures: Tex | None) -> None:
        ids = [t.id for t in textures if t is not None]
        if ids:
            gl.glDeleteTextures(len(ids), np.array(ids, np.uint32))

    def read(self, tex: Tex) -> np.ndarray:
        """Reads a texture back as (height, width, channels); 8-bit stays uint8, the rest becomes float32."""
        _, form, kind, dtype, channels = FORMATS[tex.fmt]
        gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.fbo)
        gl.glFramebufferTexture2D(gl.GL_FRAMEBUFFER, gl.GL_COLOR_ATTACHMENT0, gl.GL_TEXTURE_2D, tex.id, 0)
        gl.glPixelStorei(gl.GL_PACK_ALIGNMENT, 1)
        out = np.zeros((tex.height, tex.width, channels), dtype)
        gl.glReadPixels(0, 0, tex.width, tex.height, form, gl.GL_UNSIGNED_BYTE if dtype == np.uint8 else gl.GL_FLOAT, out)
        return out

    def draw(self, shader: str, target: Tex, inputs: dict[str, Tex] | None = None, **uniforms) -> None:
        """Runs a fragment shader over the whole target. Inputs are bound to units 0, 1, ... by sampler name."""
        program = self.program(shader)
        gl.glBindFramebuffer(gl.GL_FRAMEBUFFER, self.fbo)
        gl.glFramebufferTexture2D(gl.GL_FRAMEBUFFER, gl.GL_COLOR_ATTACHMENT0, gl.GL_TEXTURE_2D, target.id, 0)
        if gl.glCheckFramebufferStatus(gl.GL_FRAMEBUFFER) != gl.GL_FRAMEBUFFER_COMPLETE:
            raise fr.RenderError(f"{shader}: the render target {target.fmt} is incomplete")
        gl.glViewport(0, 0, target.width, target.height)
        gl.glUseProgram(program)
        for unit, (name, tex) in enumerate((inputs or {}).items()):
            gl.glActiveTexture(gl.GL_TEXTURE0 + unit)
            gl.glBindTexture(gl.GL_TEXTURE_2D, tex.id)
            loc = gl.glGetUniformLocation(program, name)
            if loc >= 0:
                gl.glUniform1i(loc, unit)
        for key, value in uniforms.items():
            loc = gl.glGetUniformLocation(program, key)
            if loc < 0:
                continue  # the compiler dropped an unused uniform
            if isinstance(value, np.ndarray):
                gl.glUniform1fv(loc, len(value), np.ascontiguousarray(value, np.float32))
            elif isinstance(value, bool) or isinstance(value, int):
                gl.glUniform1i(loc, int(value))
            elif isinstance(value, float):
                gl.glUniform1f(loc, value)
            elif len(value) == 2 and isinstance(value[0], int):
                gl.glUniform2i(loc, *value)
            elif len(value) == 2:
                gl.glUniform2f(loc, *value)
            else:
                gl.glUniform3f(loc, *value)
        gl.glBindVertexArray(self.vao)
        gl.glDrawArrays(gl.GL_TRIANGLES, 0, 3)
        self.draws += 1

    def finish(self) -> None:
        gl.glFinish()
