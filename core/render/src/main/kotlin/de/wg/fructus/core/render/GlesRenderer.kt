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
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** The renderer could not set up OpenGL ES or a shader failed. */
class RenderException(message: String) : RuntimeException(message)

/** Result of one render: the 8-bit output and, on request, the linear RGBA16F values before step 15. */
class RenderResult(val output: Bitmap, val linear: FloatArray?)

/**
 * One entry of `shader/chain.json`: [inputs] maps samplers to the earlier result they read (null: the pass
 * before; "source" is the decoded image; a list names alternatives, the first that exists is used), [stages]
 * are the stages that all have to be set for the pass to run (empty: always), [dir] the direction of a blur
 * pass, [group] the set of uniforms from the slider mapping the pass takes, [fixed] its own numbers. A pass
 * with [f32] writes RGBA32F instead of RGBA16F. Every texture is read with nearest filtering.
 */
private class PassDef(
    val name: String,
    val program: Int,
    val stages: Set<String>,
    val inputs: Map<String, Any?>,
    val dir: IntArray?,
    val group: String?,
    val fixed: Map<String, Any>,
    val f32: Boolean,
)

/** The `analysis` section of `chain.json`: the guides of the local sliders, computed once per render. */
private class AnalysisDef(
    val edge: Int,
    val chunk: Int,
    val chunkPasses: List<String>,
    val accumulate: Int,
    val passes: List<PassDef>,
)

/** What every pass of one render shares: the parameters and the numbers the mapping made of them. */
private class Frame(
    val params: RenderParams,
    val tone: ToneUniforms,
    val spatial: SpatialUniforms,
    val local: LocalUniforms,
    val filter: FilterUniforms,
    val source: PixelSize,
    val output: PixelSize,
) {
    /** Texels read around a tile before the geometry: Noise Reduction plus the filter (their margins add up). */
    val preMargin: Int = local.preMargin + filter.margin

    /** The uniforms per group of `chain.json`: those of the local sliders and of the filter. */
    val groups: Map<String, Map<String, Any>> = local.groups + filter.groups

    /** The stages that are set: the passes of the other stages are not run. */
    val active: Set<String> = buildSet {
        if (spatial.sharpness) add("sharpness")
        if (spatial.vignette) add("vignette")
        if (local.noise) add("noise")
        if (local.local) add("local")
        if (local.definition) add("definition")
        if (filter.look) add("look")
        if (filter.gym) add("gym")
        // The analysis image after the local and tone passes feeds the guides of Definition and of the body filter.
        if (local.definition || filter.gym) add("detail")
    }
}

/**
 * Runs the passes of `shader/chain.json` with OpenGL ES 3 on its own offscreen EGL context, with
 * RGBA16F intermediate targets. Use one instance per thread; it is not thread-safe.
 */
class GlesRenderer(assets: AssetManager) : AutoCloseable {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    private val passes: List<PassDef>
    private val analysis: AnalysisDef
    private val sliderTables: SliderTables
    private val filters: FilterCatalog
    private val vao: Int
    private val fbo: Int

    /** GL_RENDERER of the driver, for reports. */
    val rendererName: String

    /**
     * Debug hook: when set, every pass of the analysis (`an:` prefix) and of the tile chain (`t:` prefix) hands
     * its result as floats (name, width, height, RGBA values) to it, to find where two drivers first differ.
     */
    var trace: ((String, Int, Int, FloatArray) -> Unit)? = null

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
        val compiled = HashMap<String, Int>() // passes that share a fragment share one program
        fun programOf(fragment: String) = compiled.getOrPut(fragment) { program(vertex, assets.readText("shader/$fragment"), fragment) }
        fun pass(pass: JSONObject): PassDef {
            val inputs = LinkedHashMap<String, Any?>().apply { put("u_src", null) }
            pass.optJSONObject("inputs")?.let { o ->
                o.keys().forEach { k -> inputs[k] = o.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } } ?: o.getString(k) }
            }
            val fixed = LinkedHashMap<String, Any>()
            pass.optJSONObject("uniforms")?.let { o ->
                o.keys().forEach { k -> fixed[k] = o.get(k).let { v -> if (v is Double) v.toFloat() else (v as Number).toInt() } }
            }
            val stages = when (val w = pass.opt("when")) {
                null -> emptySet()
                is JSONArray -> List(w.length()) { w.getString(it) }.toSet()
                else -> setOf(w.toString())
            }
            return PassDef(
                name = pass.getString("name"),
                program = programOf(pass.getString("fragment")),
                stages = stages,
                inputs = inputs,
                dir = pass.optJSONArray("dir")?.let { intArrayOf(it.getInt(0), it.getInt(1)) },
                group = pass.optString("group").takeIf { it.isNotEmpty() },
                fixed = fixed,
                f32 = pass.optString("format") == "f32",
            )
        }
        val list = chain.getJSONArray("passes")
        passes = (0 until list.length()).map { pass(list.getJSONObject(it)) }
        val an = chain.getJSONObject("analysis")
        val anList = an.getJSONArray("passes")
        analysis = AnalysisDef(
            edge = an.getInt("size"),
            chunk = an.getInt("chunk"),
            chunkPasses = an.getJSONArray("chunkPasses").let { a -> List(a.length()) { a.getString(it) } },
            accumulate = programOf(an.getString("accumulate")),
            passes = (0 until anList.length()).map { pass(anList.getJSONObject(it)) },
        )
        sliderTables = SliderTables(assets.readText("shader/sliders.json"))
        filters = FilterCatalog({ name -> runCatching { assets.readText("shader/$name") }.getOrNull() }, sliderTables.noiseMargin)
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
        val spatial = sliderTables.spatial(params.spatial, size)
        val local = sliderTables.local(params.sliders, params.local, source.size, analysis.edge)
        val filter = filters.uniforms(params.filter, source.size, local.analysis)
        val frame = Frame(params, sliderTables.uniforms(params.sliders, params.primaries), spatial, local, filter, source.size, size)
        val output = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        // setPixels takes unpremultiplied colours and premultiplies them for a premultiplied bitmap.
        output.isPremultiplied = premultiplied
        val linear = if (keepLinear) FloatArray(size.width * size.height * 4) else null
        // A tile is drawn with a margin for the sharpness and noise passes, so its texture is larger than the tile.
        val limit = maxOf(1, minOf(tile, maxTextureSize - 2 * (spatial.margin + frame.preMargin)))
        // The guides of Shadows, Brilliance and Definition come from the whole source and are shared by all tiles.
        val guides = if ("local" in frame.active || "definition" in frame.active || "gym" in frame.active) analyse(source, frame) else emptyMap()
        try {
            for (t in tiles(size, tileLimit(params.geometry, limit))) {
                val (rgba, lin) = renderTile(source, frame, guides, t, keepLinear)
                output.setPixels(rgbaToArgb(rgba, t.width * t.height), 0, t.width, t.left, t.top, t.width, t.height)
                if (linear != null && lin != null) {
                    for (row in 0 until t.height) {
                        System.arraycopy(lin, row * t.width * 4, linear, ((t.top + row) * size.width + t.left) * 4, t.width * 4)
                    }
                }
            }
        } finally {
            guides.values.forEach { delete(it) }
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

    /** Whether [pass] runs: all the stages it names are set. */
    private fun runs(pass: PassDef, active: Set<String>) = active.containsAll(pass.stages)

    /**
     * For every pass of [run] the texture each sampler reads: u_src defaults to the pass before ([first] for the
     * first), an input given as a list is the first alternative that exists at that point.
     */
    private fun resolve(run: List<PassDef>, preset: Set<String>, first: String): List<Map<String, String>> {
        val seen = HashSet(preset)
        var previous = first
        return run.map { pass ->
            val reads = LinkedHashMap<String, String>()
            for ((sampler, input) in pass.inputs) {
                reads[sampler] = when (input) {
                    null -> previous
                    is List<*> -> input.first { it in seen } as String
                    else -> input as String
                }
            }
            seen += pass.name
            previous = pass.name
            reads
        }
    }

    /** The uniforms every pass shares: the common ones, then those of the spatial sliders and the noise threshold. */
    private fun commonUniforms(program: Int, frame: Frame) {
        val params = frame.params
        val spatial = frame.spatial
        uniform1i(program, "u_transfer", params.transfer.uniform)
        uploadTone(program, frame.tone)
        uniform1f(program, "u_ditherAmount", params.dither)
        location(program, "u_luma")?.let { GLES30.glUniform3fv(it, 1, params.primaries.lumaWeights, 0) }
        uniform1f(program, "u_amount", spatial.amount)
        uniform1f(program, "u_limit", spatial.limit)
        uniform1f(program, "u_sigma", spatial.sigma)
        uniform1i(program, "u_mode", spatial.vignetteMode)
        uniform1f(program, "u_strength", spatial.strength)
        uniform1f(program, "u_r0", spatial.r0)
        uniform1f(program, "u_r1", spatial.r1)
        uniform2i(program, "u_full", frame.output.width, frame.output.height)
        location(program, "u_k")?.let { GLES30.glUniform3fv(it, 1, frame.local.noiseK, 0) }
        uniform2i(program, "u_srcSize", frame.source.width, frame.source.height)
    }

    /** The uniforms of one pass on top of the common ones: its group from the mapping, its own numbers, its direction. */
    private fun passUniforms(pass: PassDef, frame: Frame) {
        pass.group?.let { g -> frame.groups.getValue(g).forEach { (name, value) -> uniform(pass.program, name, value) } }
        pass.fixed.forEach { (name, value) -> uniform(pass.program, name, value) }
        pass.dir?.let { uniform2i(pass.program, "u_dir", it[0], it[1]) }
    }

    /**
     * Runs [run] on textures of [w] x [h]: the passes read what [resolve] says, every texture is freed after its
     * last read except those in [keep], and [extra] sets uniforms on top of the common and pass ones.
     */
    private fun runChain(
        run: List<PassDef>, textures: MutableMap<String, Int>, keep: Set<String>, w: Int, h: Int, first: String,
        frame: Frame, extra: (Int) -> Unit,
    ) {
        val reads = resolve(run, textures.keys.toSet(), first)
        val lastRead = HashMap<String, Int>()
        reads.forEachIndexed { i, r -> r.values.forEach { lastRead[it] = i } }
        run.forEachIndexed { i, pass ->
            val target = target(pass, w, h)
            draw(pass.program, reads[i].map { (sampler, name) -> sampler to textures.getValue(name) }, target, w, h) {
                commonUniforms(pass.program, frame)
                passUniforms(pass, frame)
                extra(pass.program)
            }
            trace?.invoke("an:" + pass.name, w, h, readFloat(0, 0, w, h))
            textures[pass.name] = target
            for ((name, last) in lastRead) {
                if (last == i && name !in keep && name != pass.name) textures.remove(name)?.let { delete(it) }
            }
            if (pass.name !in lastRead && pass.name !in keep) textures.remove(pass.name)?.let { delete(it) } // nobody reads it
        }
    }

    /**
     * The guide textures (`guide_local`, `guide_definition`): the source goes through the chunk passes in pieces of
     * `chunk` pixels and is averaged to the analysis size, then the analysis passes of `chain.json` turn that into
     * the guides. The result does not depend on the pieces, so tiles, preview and export share the same guide.
     */
    private fun analyse(source: TileSource, frame: Frame): Map<String, Int> {
        requireFloatTargets()
        val size = source.size
        val (aw, ah) = frame.local.analysis.let { it.width to it.height }
        val first = passes.filter { it.name in analysis.chunkPasses }
        var acc = texture(aw, ah, GLES30.GL_RGBA32F, GLES30.GL_FLOAT, ByteBuffer.allocateDirect(aw * ah * 16).order(ByteOrder.nativeOrder()))
        for (y0 in 0 until size.height step analysis.chunk) {
            for (x0 in 0 until size.width step analysis.chunk) {
                val rect = PixelRect(x0, y0, minOf(analysis.chunk, size.width - x0), minOf(analysis.chunk, size.height - y0))
                val textures = hashMapOf("source" to texture(rect.width, rect.height, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, source.readRgba8(rect)))
                runChain(first, textures, setOf(first.last().name), rect.width, rect.height, "source", frame) { program ->
                    uniform2i(program, "u_srcOrigin", x0, y0)
                }
                val result = textures.remove(first.last().name)!!
                val next = texture(aw, ah, GLES30.GL_RGBA32F, GLES30.GL_FLOAT, null)
                draw(analysis.accumulate, listOf("u_src" to result, "u_acc" to acc), next, aw, ah) {
                    uniform2i(analysis.accumulate, "u_chunk", x0, y0)
                    uniform2i(analysis.accumulate, "u_srcSize", size.width, size.height)
                }
                trace?.invoke("an:acc_${x0}_$y0", aw, ah, readFloat(0, 0, aw, ah))
                delete(result)
                delete(acc)
                textures.values.forEach { delete(it) }
                acc = next
            }
        }
        val run = analysis.passes.filter { runs(it, frame.active) }
        val textures = hashMapOf("analysis" to acc)
        val keep = setOf("guide_local", "guide_definition", "guide_gym")
        runChain(run, textures, keep, aw, ah, "source", frame) { program ->
            uniform2i(program, "u_srcOrigin", 0, 0)
            uniform2i(program, "u_srcSize", aw, ah)
        }
        val guides = textures.filterKeys { it in keep }
        textures.filterKeys { it !in keep }.values.forEach { delete(it) }
        checkError("analysis")
        return guides
    }

    private fun renderTile(
        source: TileSource, frame: Frame, guides: Map<String, Int>, t: PixelRect, keepLinear: Boolean,
    ): Pair<ByteBuffer, FloatArray?> {
        val params = frame.params
        val spatial = frame.spatial
        val geo = params.geometry
        val full = frame.output
        // The area drawn: the tile and the margin of the sharpness passes around it, cut at the image edge.
        // Every pass from the geometry on works on this area; the result is cut back to the tile.
        val area = withMargin(t, full, spatial.margin)
        // The passes before the geometry (noise reduction) work on the source for a still larger area.
        val base = withMargin(t, full, spatial.margin + frame.preMargin)
        val region = geo.sourceRegion(source.size, base, frame.preMargin)
        val src = texture(region.width, region.height, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, source.readRgba8(region))
        // Exact path: the source texel of the area's first output texel and the axes of the output.
        // With an angle: the source texel of upright texel (0, 0) and the axes of the upright image.
        val (first, axisX, axisY) = if (geo.isStraight) geo.uprightAffine(source.size) else geo.affine(source.size)
        val mapped = if (geo.isStraight) first else geo.sourceTexel(source.size, area.left, area.top)
        // The exact path reads relative to the texture; with an angle the shader subtracts u_region itself.
        val relative = if (geo.isStraight) Texel(0, 0) else Texel(region.left, region.top)
        val absolute = if (geo.isStraight) Texel(region.left, region.top) else Texel(0, 0)
        val upright = geo.uprightSize(source.size)
        val crop = geo.crop
        val run = passes.filter { runs(it, frame.active) }
        val reads = resolve(run, setOf("source") + guides.keys, "source")
        // Each result is freed after the last pass that reads it, as a 50 MP export renders many tiles.
        val lastRead = HashMap<String, Int>()
        reads.forEachIndexed { i, r -> r.values.forEach { lastRead[it] = i } }
        val textures = HashMap<String, Int>().apply { put("source", src); putAll(guides) }
        var w = region.width
        var h = region.height
        var linear: FloatArray? = null
        run.forEachIndexed { i, pass ->
            if (pass.name == "geometry") {
                w = area.width
                h = area.height
            }
            val target = if (pass.name == "output") {
                // The attachment still holds the result before step 15.
                if (keepLinear) linear = readFloat(t.left - area.left, t.top - area.top, t.width, t.height)
                texture(w, h, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, null)
            } else {
                target(pass, w, h)
            }
            val inputs = reads[i].map { (sampler, name) -> sampler to textures.getValue(name) }
            draw(pass.program, inputs, target, w, h) {
                val program = pass.program
                commonUniforms(program, frame)
                uniform2i(program, "u_offset", mapped.x - relative.x, mapped.y - relative.y)
                uniform2i(program, "u_region", absolute.x, absolute.y)
                uniform2i(program, "u_axisX", axisX.x, axisX.y)
                uniform2i(program, "u_axisY", axisY.x, axisY.y)
                uniform2i(program, "u_origin", area.left, area.top)
                uniform2i(program, "u_srcOrigin", region.left, region.top)
                uniform1i(program, "u_straight", if (geo.isStraight) 1 else 0)
                uniform2f(program, "u_rot", geo.angleCos.toFloat(), geo.angleSin.toFloat())
                uniform2f(program, "u_shift",
                    ((crop?.left ?: 0) + 0.5 - upright.width / 2.0).toFloat(), ((crop?.top ?: 0) + 0.5 - upright.height / 2.0).toFloat())
                uniform2f(program, "u_centre", (upright.width / 2.0 - 0.5).toFloat(), (upright.height / 2.0 - 0.5).toFloat())
                uniform2f(program, "u_max", (upright.width - 1).toFloat(), (upright.height - 1).toFloat())
                passUniforms(pass, frame)
            }
            if (pass.name != "output") trace?.invoke("t:" + pass.name, w, h, readFloat(0, 0, w, h))
            textures[pass.name] = target
            for ((name, last) in lastRead) {
                if (last == i && name !in guides) textures.remove(name)?.let { delete(it) }
            }
        }
        val out = ByteBuffer.allocateDirect(t.width * t.height * 4).order(ByteOrder.nativeOrder())
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(t.left - area.left, t.top - area.top, t.width, t.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, out)
        textures.filterKeys { it !in guides }.values.forEach { delete(it) }
        checkError("render")
        return out to linear
    }

    /** The float targets of the analysis need EXT_color_buffer_float (core in OpenGL ES 3.2). */
    private fun requireFloatTargets() {
        val version = GLES30.glGetString(GLES30.GL_VERSION) ?: ""
        val minor = Regex("""OpenGL ES (\d+)\.(\d+)""").find(version)?.destructured?.let { (a, b) -> a.toInt() * 100 + b.toInt() }
        val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        if ((minor ?: 0) < 302 && "GL_EXT_color_buffer_float" !in extensions) {
            throw RenderException("this GPU cannot draw to 32-bit float textures (EXT_color_buffer_float is missing), which Shadows, Brilliance and Definition need; set them to 0")
        }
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

    /** Reads the part ([x], [y], [w], [h]) of the attached target as floats. */
    private fun readFloat(x: Int, y: Int, w: Int, h: Int): FloatArray {
        val buffer = ByteBuffer.allocateDirect(w * h * 16).order(ByteOrder.nativeOrder())
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
        GLES30.glReadPixels(x, y, w, h, GLES30.GL_RGBA, GLES30.GL_FLOAT, buffer)
        checkError("read RGBA16F as float")
        val floats: FloatBuffer = buffer.asFloatBuffer()
        return FloatArray(w * h * 4).also { floats.get(it) }
    }

    private inline fun draw(program: Int, inputs: List<Pair<String, Int>>, target: Int, w: Int, h: Int, uniforms: () -> Unit) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, target, 0)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            throw RenderException("render target incomplete; RGBA16F needs EXT_color_buffer_half_float, RGBA32F EXT_color_buffer_float")
        }
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(program)
        inputs.forEachIndexed { unit, (sampler, texture) ->
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            uniform1i(program, sampler, unit)
        }
        uniforms()
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        checkError("draw of program $program with ${inputs.size} inputs ${inputs.joinToString { it.first }}")
    }

    /** A texture read with nearest filtering only: the shaders make their own interpolation from texelFetch. */
    private fun texture(w: Int, h: Int, internal: Int, type: Int, data: ByteBuffer?): Int {
        val tex = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        val filter = GLES30.GL_NEAREST
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internal, w, h, 0, GLES30.GL_RGBA, type, data)
        return tex
    }

    /** An empty target for the result of [pass]: RGBA16F, or RGBA32F for a pass that asks for it. */
    private fun target(pass: PassDef, w: Int, h: Int): Int =
        if (pass.f32) texture(w, h, GLES30.GL_RGBA32F, GLES30.GL_FLOAT, null)
        else texture(w, h, GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT, null)

    private fun delete(texture: Int) = GLES30.glDeleteTextures(1, intArrayOf(texture), 0)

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

    /** Sets a uniform by the type of its value: `Int`, `Float`, or a `FloatArray` (2 floats a `vec2`, 3 a `vec3`, more a float array). */
    private fun uniform(program: Int, name: String, value: Any) {
        val at = location(program, name) ?: return
        when (value) {
            is Int -> GLES30.glUniform1i(at, value)
            is Float -> GLES30.glUniform1f(at, value)
            is FloatArray -> when (value.size) {
                2 -> GLES30.glUniform2fv(at, 1, value, 0)
                3 -> GLES30.glUniform3fv(at, 1, value, 0)
                else -> GLES30.glUniform1fv(at, value.size, value, 0)
            }
            else -> throw RenderException("$name: unsupported uniform ${value::class.simpleName}")
        }
        // A value of the wrong type is an invalid operation here, not at the read that follows.
        if (GLES30.glGetError() != GLES30.GL_NO_ERROR) {
            val count = IntArray(1).also { GLES30.glGetProgramiv(program, GLES30.GL_ACTIVE_UNIFORMS, it, 0) }[0]
            val declared = (0 until count).joinToString { i ->
                val size = IntArray(1); val type = IntArray(1)
                "${GLES30.glGetActiveUniform(program, i, size, 0, type, 0)}:0x${type[0].toString(16)}[${size[0]}]"
            }
            throw RenderException("uniform $name (${value::class.simpleName}${(value as? FloatArray)?.size ?: ""}) at $at of program $program: $declared")
        }
    }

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
