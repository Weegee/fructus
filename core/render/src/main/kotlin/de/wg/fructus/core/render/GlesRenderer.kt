// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** The renderer could not set up OpenGL ES or a shader failed. */
class RenderException(message: String) : RuntimeException(message)

/** Result of one render: the 8-bit output and, on request, the linear RGBA16F values before step 15. */
class RenderResult(val output: Bitmap, val linear: FloatArray?)

/**
 * Runs the passes of `shader/chain.json` with OpenGL ES 3 on its own offscreen EGL context, with
 * RGBA16F intermediate targets. Use one instance per thread; it is not thread-safe.
 */
class GlesRenderer(assets: AssetManager) : AutoCloseable {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    private val passes: List<Pair<String, Int>>
    private val sliderTables: SliderTables
    private val vao: Int
    private val fbo: Int

    /** GL_RENDERER of the driver, for reports. */
    val rendererName: String

    /** GL_MAX_TEXTURE_SIZE of the driver. */
    val maxTextureSize: Int

    init {
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw RenderException("eglInitialize failed")
        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) || count[0] == 0) {
            throw RenderException("no OpenGL ES 3 pbuffer configuration")
        }
        val config = configs[0]!!
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) throw RenderException("eglCreateContext failed")
        surface = EGL14.eglCreatePbufferSurface(display, config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        if (surface == EGL14.EGL_NO_SURFACE) throw RenderException("eglCreatePbufferSurface failed")
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw RenderException("eglMakeCurrent failed")

        rendererName = GLES30.glGetString(GLES30.GL_RENDERER) ?: "unknown"
        maxTextureSize = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
        val chain = JSONObject(assets.readText("shader/chain.json"))
        val vertex = assets.readText("shader/" + chain.getString("vertex"))
        val list = chain.getJSONArray("passes")
        passes = (0 until list.length()).map { i ->
            val pass = list.getJSONObject(i)
            val fragment = pass.getString("fragment")
            pass.getString("name") to program(vertex, assets.readText("shader/$fragment"), fragment)
        }
        sliderTables = SliderTables(assets.readText("shader/sliders.json"))
        vao = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]
        fbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
    }

    /**
     * Renders [source] with [params] tile by tile into a new ARGB_8888 bitmap of exactly
     * [Geometry.outputSize]: unpremultiplied for the encoders, or [premultiplied] for drawing on a
     * Canvas, which refuses unpremultiplied bitmaps with alpha. [keepLinear] also returns the
     * linear values (for tests).
     */
    fun render(
        source: TileSource,
        params: RenderParams,
        tile: Int = EXPORT_TILE,
        keepLinear: Boolean = false,
        premultiplied: Boolean = false,
    ): RenderResult {
        val size = params.geometry.outputSize(source.size)
        val output = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        // setPixels takes unpremultiplied colours and premultiplies them for a premultiplied bitmap.
        output.isPremultiplied = premultiplied
        val linear = if (keepLinear) FloatArray(size.width * size.height * 4) else null
        for (t in tiles(size, tileLimit(params.geometry, minOf(tile, maxTextureSize)))) {
            val (rgba, lin) = renderTile(source, params, t, keepLinear)
            output.setPixels(rgbaToArgb(rgba, t.width * t.height), 0, t.width, t.left, t.top, t.width, t.height)
            if (linear != null && lin != null) {
                for (row in 0 until t.height) {
                    System.arraycopy(lin, row * t.width * 4, linear, ((t.top + row) * size.width + t.left) * 4, t.width * 4)
                }
            }
        }
        return RenderResult(output, linear)
    }

    /**
     * Renders the preview: [source] scaled to [previewSize] and drawn in one pass, premultiplied for the
     * screen. The geometry is scaled with the picture ([Geometry.scaled]), so crop and angle show the
     * same part as the export does. The result is tagged with the colour space of [source].
     */
    fun renderPreview(source: Bitmap, params: RenderParams, longEdge: Int = PREVIEW_LONG_EDGE): Bitmap {
        val full = PixelSize(source.width, source.height)
        val target = previewSize(full, longEdge)
        val scaled = if (target == full) source else Bitmap.createScaledBitmap(source, target.width, target.height, true)
        val previewParams = params.copy(geometry = params.geometry.scaled(full, target), primaries = Primaries.of(source.colorSpace))
        val output = render(BitmapTileSource(scaled), previewParams, tile = maxOf(target.width, target.height), premultiplied = true).output
        // The shaders keep the source's encoding, so the preview is in the source's colour space too.
        val space = source.colorSpace
        if (space is ColorSpace.Rgb && !space.isSrgb) output.setColorSpace(space)
        return output
    }

    private fun renderTile(source: TileSource, params: RenderParams, t: PixelRect, keepLinear: Boolean): Pair<ByteBuffer, FloatArray?> {
        val geo = params.geometry
        val region = geo.sourceRegion(source.size, t)
        val src = texture(region.width, region.height, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, source.readRgba8(region))
        // Exact path: the source texel of the tile's first output texel and the axes of the output.
        // With an angle: the source texel of upright texel (0, 0) and the axes of the upright image.
        val (first, axisX, axisY) = if (geo.isStraight) geo.uprightAffine(source.size) else geo.affine(source.size)
        val mapped = if (geo.isStraight) first else geo.sourceTexel(source.size, t.left, t.top)
        // The exact path reads relative to the texture; with an angle the shader subtracts u_region itself.
        val relative = if (geo.isStraight) Texel(0, 0) else Texel(region.left, region.top)
        val absolute = if (geo.isStraight) Texel(region.left, region.top) else Texel(0, 0)
        val upright = geo.uprightSize(source.size)
        val crop = geo.crop
        val tone = sliderTables.uniforms(params.sliders, params.primaries)
        var current = src
        var w = region.width
        var h = region.height
        var linear: FloatArray? = null
        for ((name, program) in passes) {
            if (name == "geometry") {
                w = t.width
                h = t.height
            }
            val target = if (name == "output") {
                if (keepLinear) linear = readFloat(w, h)
                texture(w, h, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, null)
            } else {
                texture(w, h, GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT, null)
            }
            draw(program, current, target, w, h) {
                uniform1i(program, "u_transfer", params.transfer.uniform)
                uploadTone(program, tone)
                uniform1f(program, "u_ditherAmount", params.dither)
                location(program, "u_luma")?.let { GLES30.glUniform3fv(it, 1, params.primaries.lumaWeights, 0) }
                uniform2i(program, "u_offset", mapped.x - relative.x, mapped.y - relative.y)
                uniform2i(program, "u_region", absolute.x, absolute.y)
                uniform2i(program, "u_axisX", axisX.x, axisX.y)
                uniform2i(program, "u_axisY", axisY.x, axisY.y)
                uniform2i(program, "u_origin", t.left, t.top)
                uniform1i(program, "u_straight", if (geo.isStraight) 1 else 0)
                uniform2f(program, "u_rot", geo.angleCos.toFloat(), geo.angleSin.toFloat())
                uniform2f(program, "u_shift",
                    ((crop?.left ?: 0) + 0.5 - upright.width / 2.0).toFloat(), ((crop?.top ?: 0) + 0.5 - upright.height / 2.0).toFloat())
                uniform2f(program, "u_centre", (upright.width / 2.0 - 0.5).toFloat(), (upright.height / 2.0 - 0.5).toFloat())
                uniform2f(program, "u_max", (upright.width - 1).toFloat(), (upright.height - 1).toFloat())
            }
            // Each pass reads only the one before: free that one now, as a 50 MP export renders many tiles.
            GLES30.glDeleteTextures(1, intArrayOf(current), 0)
            current = target
        }
        val out = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, out)
        GLES30.glDeleteTextures(1, intArrayOf(current), 0)
        checkError("render")
        return out to linear
    }

    private fun uploadTone(program: Int, t: ToneUniforms) {
        uniform1f(program, "u_blackPoint", t.blackPoint)
        uniform1f(program, "u_ev", t.ev)
        uniform1i(program, "u_stages", t.stages)
        location(program, "u_curve")?.let { GLES30.glUniform4fv(it, t.curve.size / 4, t.curve, 0) }
        location(program, "u_chroma")?.let { GLES30.glUniform4fv(it, t.chroma.size / 4, t.chroma, 0) }
        uniform1f(program, "u_brightness", t.brightness)
        uniform1f(program, "u_contrast", t.contrast)
        location(program, "u_wbGain")?.let { GLES30.glUniform3fv(it, 1, t.wbGain, 0) }
        uniform1f(program, "u_saturation", t.saturation)
        location(program, "u_vibrance")?.let { GLES30.glUniform3fv(it, 1, t.vibrance, 0) }
        // The matrices are row-major here and column-major in GL: transpose on upload.
        location(program, "u_clipTo")?.let { GLES30.glUniformMatrix3fv(it, 1, true, t.clipTo, 0) }
        location(program, "u_clipFrom")?.let { GLES30.glUniformMatrix3fv(it, 1, true, t.clipFrom, 0) }
    }

    private fun readFloat(w: Int, h: Int): FloatArray {
        val buffer = ByteBuffer.allocateDirect(w * h * 16).order(ByteOrder.nativeOrder())
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_FLOAT, buffer)
        checkError("read RGBA16F as float")
        val floats: FloatBuffer = buffer.asFloatBuffer()
        return FloatArray(w * h * 4).also { floats.get(it) }
    }

    private inline fun draw(program: Int, src: Int, target: Int, w: Int, h: Int, uniforms: () -> Unit) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, target, 0)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            throw RenderException("render target incomplete; RGBA16F needs EXT_color_buffer_half_float")
        }
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, src)
        uniform1i(program, "u_src", 0)
        uniforms()
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun texture(w: Int, h: Int, internal: Int, type: Int, data: ByteBuffer?): Int {
        val tex = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internal, w, h, 0, GLES30.GL_RGBA, type, data)
        return tex
    }

    private fun program(vertex: String, fragment: String, name: String): Int {
        fun compile(kind: Int, source: String): Int {
            val shader = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, it, 0) }[0]
            if (ok == 0) throw RenderException("$name: ${GLES30.glGetShaderInfoLog(shader)}")
            return shader
        }
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, compile(GLES30.GL_VERTEX_SHADER, vertex))
        GLES30.glAttachShader(program, compile(GLES30.GL_FRAGMENT_SHADER, fragment))
        GLES30.glLinkProgram(program)
        val ok = IntArray(1).also { GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, it, 0) }[0]
        if (ok == 0) throw RenderException("$name: ${GLES30.glGetProgramInfoLog(program)}")
        return program
    }

    private fun location(program: Int, name: String): Int? =
        GLES30.glGetUniformLocation(program, name).takeIf { it >= 0 }

    private fun uniform1i(program: Int, name: String, v: Int) { location(program, name)?.let { GLES30.glUniform1i(it, v) } }
    private fun uniform1f(program: Int, name: String, v: Float) { location(program, name)?.let { GLES30.glUniform1f(it, v) } }
    private fun uniform2f(program: Int, name: String, x: Float, y: Float) { location(program, name)?.let { GLES30.glUniform2f(it, x, y) } }
    private fun uniform2i(program: Int, name: String, x: Int, y: Int) { location(program, name)?.let { GLES30.glUniform2i(it, x, y) } }

    private fun checkError(what: String) {
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw RenderException("$what: GL error 0x${error.toString(16)}")
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }
}

private fun AssetManager.readText(path: String): String = open(path).use { it.readBytes().decodeToString() }
