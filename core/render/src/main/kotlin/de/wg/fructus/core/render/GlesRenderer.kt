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
import android.opengl.GLUtils
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** Bytes the live preview may keep as results of passes, and as freed textures waiting for the next render. */
private const val LIVE_CACHE_BYTES = 200L shl 20
private const val POOL_BYTES = 96L shl 20

/** Up to this many bytes of linear chunks a measuring session keeps (12 MP are 96 MB); a larger photo keeps its uploads. */
private const val MEASURE_LINEAR_BYTES = 128L shl 20

/** Bitmaps of the live preview ring; one is on screen, the Compose pipeline may still hold the one before. */
private const val RING_SIZE = 4

/**
 * How old the guides of the local sliders may get in a draft render of the live preview, in milliseconds. A refresh
 * draws the whole analysis (20 passes instead of 5, 30 to 60 ms on the reference phone), so every refresh is a late
 * frame: with Shadows and Brilliance set, a refresh every 120 ms made about one frame in seven late (fj9y40).
 */
const val GUIDE_REFRESH_MS = 300L

/** EGL_IMG_context_priority: the attribute and its lowest level. */
private const val EGL_CONTEXT_PRIORITY_LEVEL_IMG = 0x3100
private const val EGL_CONTEXT_PRIORITY_LOW_IMG = 0x3103

/** The textures the analysis leaves for the chain. */
private val GUIDES = setOf("guide_local", "guide_definition", "guide_gym")

/** The pass of the analysis whose result is the measure image of Auto. */
private const val MEASURE = "an_tone"

/**
 * The passes that end a long stretch of the chain. The live cache keeps their results when there is room, so that
 * the first step of another slider does not start from the source.
 */
private val STAGE_ENDS = GUIDES + setOf(MEASURE, "noise_final", "tone", "gym_finish", "geometry")

/** The renderer could not set up OpenGL ES or a shader failed. */
class RenderException(message: String) : RuntimeException(message)

/** What one [GlesRenderer.renderLive] cost: [renderMs] in all, [copyMs] of it for copying the result into the bitmap, and how many passes were drawn or taken from the cache. */
class LiveStats(val renderMs: Float, val copyMs: Float, val drawn: Int, val reused: Int)

/** The preview bitmap of [GlesRenderer.renderLive] (premultiplied, ARGB_8888, in the colour space of the source) and what it cost. */
class LiveFrame(val bitmap: Bitmap, val stats: LiveStats)

/** A picture [GlesRenderer.renderLiveSurface] drew to the display surface: its size in pixels and what it cost (copyMs is 0). */
class SurfaceFrame(val width: Int, val height: Int, val stats: LiveStats)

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
    // lateinit so that releaseEgl can tell, when the constructor fails half way, what exists to be destroyed.
    @Suppress("UNNECESSARY_LATEINIT")
    private lateinit var context: EGLContext

    @Suppress("UNNECESSARY_LATEINIT")
    private lateinit var surface: EGLSurface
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

    private val assetManager = assets
    private var vertexSource = ""

    /** The configuration of the context when it can also make window surfaces; null when it cannot. */
    private var windowConfig: EGLConfig? = null
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var blit = 0

    init {
        // A failure half way (no configuration, a shader that does not compile) must not leave EGL set up: close() never runs.
        try {
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw RenderException("eglInitialize failed")
            fun choose(attribs: IntArray): EGLConfig? {
                val configs = arrayOfNulls<EGLConfig>(1)
                val count = IntArray(1)
                return if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) configs[0] else null
            }
            // One configuration for the pbuffer and for the window surface of the zero-copy preview, so that the
            // context fits both; without such a configuration the renderer works as before and has no display.
            windowConfig = choose(intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            ))
            val config = windowConfig ?: choose(intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            )) ?: throw RenderException("no OpenGL ES 3 pbuffer configuration")
            // Low priority where the driver knows the idea: when the window and this chain both have work for the GPU,
            // the frame of the window goes first. The picture arrives a moment later, the sliders keep moving.
            val lowPriority = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS)?.split(' ')?.contains("EGL_IMG_context_priority") == true
            val priority = if (lowPriority) intArrayOf(EGL_CONTEXT_PRIORITY_LEVEL_IMG, EGL_CONTEXT_PRIORITY_LOW_IMG) else intArrayOf()
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3) + priority + intArrayOf(EGL14.EGL_NONE), 0)
            if (context == EGL14.EGL_NO_CONTEXT) throw RenderException("eglCreateContext failed")
            surface = EGL14.eglCreatePbufferSurface(display, config,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            if (surface == EGL14.EGL_NO_SURFACE) throw RenderException("eglCreatePbufferSurface failed")
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw RenderException("eglMakeCurrent failed")

            rendererName = GLES30.glGetString(GLES30.GL_RENDERER) ?: "unknown"
            maxTextureSize = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]
            val chain = JSONObject(assets.readText("shader/chain.json"))
            val vertex = assets.readText("shader/" + chain.getString("vertex"))
            vertexSource = vertex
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
        } catch (e: Throwable) {
            releaseEgl()
            throw e
        }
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
        val grid = tiles(size, tileLimit(params.geometry, limit))
        // One read buffer and one colour array serve every tile: a 2048 x 2048 tile is 17 MB of each.
        val largest = grid.maxOf { it.width * it.height }
        val readBuffer = ByteBuffer.allocateDirect(largest * 4).order(ByteOrder.nativeOrder())
        val colours = IntArray(largest)
        scoped {
            // The guides of Shadows, Brilliance and Definition come from the whole source and are shared by all tiles.
            val guides = if ("local" in frame.active || "definition" in frame.active || "gym" in frame.active) analyse(source, frame) else emptyMap()
            try {
                for (t in grid) {
                    val (rgba, lin) = renderTile(source, frame, guides, t, keepLinear, scratch = readBuffer)
                    output.setPixels(rgbaToArgb(rgba, t.width * t.height, colours), 0, t.width, t.left, t.top, t.width, t.height)
                    if (linear != null && lin != null) {
                        for (row in 0 until t.height) {
                            System.arraycopy(lin, row * t.width * 4, linear, ((t.top + row) * size.width + t.left) * 4, t.width * 4)
                        }
                    }
                }
            } finally {
                guides.values.forEach { delete(it) }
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

    /**
     * The measure image of Auto: [source] averaged to the analysis size (512 px on the long edge) through the chunk
     * passes, then the local and tone passes of the analysis, read as floats with row 0 at the top. Only the sliders
     * of those passes act on it; geometry, filter and the spatial sliders do not. Nothing is cached, so the result
     * depends on [source] and [params] alone. Call it on the thread of this renderer, like the other renders.
     */
    fun measure(source: Bitmap, params: RenderParams): MeasureImage = measuring(source) { it(params) }

    /**
     * Several measure images of one [source], as Auto takes them in one tap: [block] gets a [Measurer], which gives
     * the measure image for a set of render parameters, the same as [measure], bit for bit. What does not depend on
     * the parameters is done once and kept until [block] returns:
     * - The source is uploaded once, an opaque ARGB_8888 bitmap in one piece straight from its pixels.
     * - A photo of up to 16 MP keeps its chunks in linear light (24 MB of texture per 3 MP), so a further measure
     *   image starts after the first chunk pass; a larger photo keeps the upload (12 MB per 3 MP).
     * - A chunk pass that changes nothing for the parameters asked is not drawn.
     * - The sum of the chunks is kept, so a measure image that differs from the one before only in sliders of the
     *   analysis passes runs just those.
     * Call it on the thread of this renderer.
     */
    fun <T> measuring(source: Bitmap, block: (measure: Measurer) -> T): T {
        val tiles = BitmapTileSource(source)
        val linear = measureShortcuts && tiles.size.width.toLong() * tiles.size.height * 8 <= MEASURE_LINEAR_BYTES
        val session = MeasureSession(linear)
        try {
            return block(Measurer(tiles, session))
        } finally {
            val kept = session.uploads.values + session.linear.values.map { it.texture } + listOf(session.whole, session.sum)
            for (texture in kept) {
                if (texture == 0) continue
                measureChunks -= texture
                delete(texture)
            }
        }
    }

    /** What the block of [measuring] measures with: call it like a function for a measure image. */
    inner class Measurer internal constructor(private val tiles: BitmapTileSource, private val session: MeasureSession) {
        /** The measure image for [params], as [measure] gives it. */
        operator fun invoke(params: RenderParams): MeasureImage = measureTiles(tiles, params, session)

        /**
         * A hint that a measure image will be asked for whose Exposure, Black Point, Warmth and Tint are those of
         * [params], whatever its other sliders: the GPU starts on the chunk passes and their sum now, and the call
         * returns without waiting for it. Changes no measure image; without the call, or with other values, the
         * work is simply done when the image is asked for.
         */
        fun prepare(params: RenderParams) {
            if (!measureShortcuts || !sumKeyKnown) return
            requireFloatTargets()
            val frame = measureFrame(tiles, params)
            val (aw, ah) = frame.local.analysis.let { it.width to it.height }
            sessionSum(tiles, frame, passes.filter { it.name in analysis.chunkPasses }, aw, ah, session)
            checkError("prepared sum")
            GLES30.glFlush()
        }
    }

    /**
     * Test hook: false makes a measuring session upload chunk by chunk and draw every chunk pass and the sum for
     * every measure image, the plain way that the shortcuts of [measuring] must match bit for bit.
     */
    internal var measureShortcuts = true

    /** The result of the first chunk pass for one chunk, and the key of the uniforms it was drawn with. */
    internal class LinearChunk(val key: Long, val texture: Int)

    /**
     * What a [measuring] block keeps: per chunk its linear form ([keepLinear]) or else the upload; [whole], the
     * source in one texture that the first chunk pass reads its chunks from; and [sum], the last sum of the chunks
     * with what it was made from ([sumKey]). A texture is 0 while it is not there.
     */
    internal class MeasureSession(val keepLinear: Boolean) {
        val uploads = HashMap<PixelRect, Int>()
        val linear = HashMap<PixelRect, LinearChunk>()
        var whole = 0

        /** False once the source turned out not to go into one texture. */
        var wholeFits = true
        var sum = 0
        var sumKey: List<Any> = emptyList()
    }

    /** The textures a [measuring] block keeps: no pass may free them before the block ends. */
    private val measureChunks = HashSet<Int>()

    /**
     * Whether [sumKey] names everything the sum of the chunks depends on: it knows the chunk passes `linearize`
     * and `exposure`. With other chunk passes in `chain.json` no sum is kept.
     */
    private val sumKeyKnown: Boolean get() = analysis.chunkPasses == listOf("linearize", "exposure")

    /** What the chunk passes read of [frame]: two sums of the same source are the same when these are. */
    private fun sumKey(frame: Frame): List<Any> =
        listOf<Any>(frame.params.transfer.uniform) + sliderTables.exposurePassInputs(frame.tone)

    /** The sum of the chunks for [frame] in a measuring session: the kept one when it was made from the same values. */
    private fun sessionSum(source: TileSource, frame: Frame, first: List<PassDef>, aw: Int, ah: Int, session: MeasureSession): Int {
        if (!measureShortcuts || !sumKeyKnown) return accumulate(source, frame, first, aw, ah, null, session)
        val key = sumKey(frame)
        if (session.sum != 0 && session.sumKey == key) return session.sum
        if (session.sum != 0) {
            measureChunks -= session.sum
            delete(session.sum)
            session.sum = 0
        }
        val sum = accumulate(source, frame, first, aw, ah, null, session)
        measureChunks += sum
        session.sum = sum
        session.sumKey = key
        return sum
    }

    /** The frame of a measure image: only the sliders of the chunk and analysis passes act on it. */
    private fun measureFrame(tiles: BitmapTileSource, params: RenderParams): Frame {
        val measureParams = params.copy(primaries = Primaries.of(tiles.bitmap.colorSpace), filter = FilterParams())
        val local = sliderTables.local(measureParams.sliders, measureParams.local, tiles.size, analysis.edge)
        val filter = filters.uniforms(measureParams.filter, tiles.size, local.analysis)
        val spatial = sliderTables.spatial(measureParams.spatial, tiles.size)
        return Frame(measureParams, sliderTables.uniforms(measureParams.sliders, measureParams.primaries), spatial, local, filter, tiles.size, tiles.size)
    }

    private fun measureTiles(tiles: BitmapTileSource, params: RenderParams, chunks: MeasureSession): MeasureImage {
        val frame = measureFrame(tiles, params)
        val kept = analyse(tiles, frame, measure = true, chunks = chunks)
        try {
            val (aw, ah) = frame.local.analysis.let { it.width to it.height }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, kept.getValue(MEASURE), 0)
            // Texture row 0 is image row 0 (linearize.frag), so the rows come back top first, as in the bench.
            return MeasureImage(aw, ah, readFloat(0, 0, aw, ah))
        } finally {
            kept.values.forEach { release(it) }
        }
    }

    // -- the live preview: what is kept from one render to the next so that a slider drag costs only what changed ----

    /** The results of the passes of the last live render, by pass name; see [renderLive]. */
    private val liveCache = PassCache(LIVE_CACHE_BYTES)
    private var cache: PassCache? = null
    private val liveNames = HashSet<String>()

    /** The key each pass had when the live preview last ran its chain: what differs is what the slider changes. */
    private val lastKeys = HashMap<String, Long>()
    private var drawnCount = 0
    private var reusedCount = 0

    private var scaledFrom: Bitmap? = null
    private var scaledTo: Bitmap? = null
    private var liveSource: BitmapTileSource? = null
    private var liveBuffer: ByteBuffer? = null
    private var ring: Ring? = null

    /** A few bitmaps to read the preview into, one after the other: the one on screen is never written to. */
    private class Ring(val width: Int, val height: Int, val space: ColorSpace, val alpha: Boolean) {
        private val bitmaps = Array(RING_SIZE) { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, alpha, space) }
        private var next = 0
        fun fits(w: Int, h: Int, s: ColorSpace, a: Boolean) = w == width && h == height && s == space && a == alpha
        fun take(): Bitmap = bitmaps[next].also { next = (next + 1) % bitmaps.size }
    }

    /**
     * Renders the preview of [source] for the screen: the same image as [renderPreview], made for being redrawn
     * on every move of a slider. What does not change between two calls is kept on the GPU: the source texture,
     * the guides of the local sliders and the result of every pass whose inputs and uniforms are the same as in
     * the render before, so a slider only runs the passes from its stage on. The result is read straight into one
     * of a ring of bitmaps, premultiplied by the shader, without a pass over the pixels on the CPU. Call it on
     * the thread of this renderer; the bitmap stays valid for the next [RING_SIZE] - 1 calls.
     *
     * With [draft] (a slider is being dragged) the guides of the local sliders may be up to [GUIDE_REFRESH_MS] old:
     * a step of Exposure, Black Point, Warmth or Tint then runs the few passes of the chain instead of the whole
     * analysis as well. The render after the drag passes false and is exact.
     */
    fun renderLive(source: Bitmap, params: RenderParams, longEdge: Int = PREVIEW_LONG_EDGE, draft: Boolean = false): LiveFrame {
        val r = live(source, params, longEdge, false, draft)!!
        return LiveFrame(r.bitmap!!, r.stats)
    }

    /** Why the display surface does not work (a failed render into it, a lost surface); null while it does. */
    var displayFailure: String? = null
        private set

    /** Whether the context can make window surfaces, so that [attachDisplay] can work. */
    val displayCapable: Boolean get() = windowConfig != null

    /** Whether a display surface is attached. */
    val hasDisplay: Boolean get() = windowSurface != EGL14.EGL_NO_SURFACE

    /**
     * Makes [target] (the surface of the preview on screen) the place [renderLiveSurface] draws to. Call it on the
     * thread of this renderer; it throws [RenderException] when the surface cannot be used.
     */
    fun attachDisplay(target: android.view.Surface) {
        val config = windowConfig ?: throw RenderException("no EGL configuration for window surfaces")
        detachDisplay()
        displayFailure = null
        if (blit == 0) blit = program(vertexSource, assetManager.readText("shader/blit.frag"), "blit")
        val ws = EGL14.eglCreateWindowSurface(display, config, target, intArrayOf(EGL14.EGL_NONE), 0)
        if (ws == EGL14.EGL_NO_SURFACE) {
            throw RenderException("eglCreateWindowSurface failed: 0x" + Integer.toHexString(EGL14.eglGetError()))
        }
        val current = EGL14.eglMakeCurrent(display, ws, ws, context)
        // The swap must not wait for the display: the preview is redrawn as fast as the sliders move.
        if (current) EGL14.eglSwapInterval(display, 0)
        val error = EGL14.eglGetError()
        EGL14.eglMakeCurrent(display, surface, surface, context)
        if (!current) {
            EGL14.eglDestroySurface(display, ws)
            throw RenderException("eglMakeCurrent on the display surface failed: 0x" + Integer.toHexString(error))
        }
        windowSurface = ws
    }

    /** Lets go of the display surface; call it before the surface is released. */
    fun detachDisplay() {
        val ws = windowSurface
        if (ws == EGL14.EGL_NO_SURFACE) return
        windowSurface = EGL14.EGL_NO_SURFACE
        EGL14.eglMakeCurrent(display, surface, surface, context)
        EGL14.eglDestroySurface(display, ws)
    }

    /**
     * Like [renderLive], but the picture goes straight to the display surface: no readback, no bitmap. Returns the
     * size of the picture, which the surface should have, or null when nothing was drawn (no surface, a source
     * whose colours the surface cannot carry, a picture larger than one texture, a lost surface; [displayFailure]
     * says which when it is an error): the caller then calls [renderLive].
     */
    fun renderLiveSurface(source: Bitmap, params: RenderParams, longEdge: Int = PREVIEW_LONG_EDGE, draft: Boolean = false): SurfaceFrame? {
        if (windowSurface == EGL14.EGL_NO_SURFACE) return null
        // A window surface carries no colour profile: only sRGB pictures look the same there as in a bitmap.
        if (source.config != Bitmap.Config.ARGB_8888 || source.colorSpace != ColorSpace.get(ColorSpace.Named.SRGB)) return null
        val r = live(source, params, longEdge, true, draft) ?: return null
        return SurfaceFrame(r.size.width, r.size.height, r.stats)
    }

    private class LiveResult(val bitmap: Bitmap?, val size: PixelSize, val stats: LiveStats)

    private fun live(source: Bitmap, params: RenderParams, longEdge: Int, display: Boolean, draft: Boolean): LiveResult? {
        val started = System.nanoTime()
        val full = PixelSize(source.width, source.height)
        val target = previewSize(full, longEdge)
        val scaled = when {
            target == full -> source
            scaledFrom === source && scaledTo?.let { it.width == target.width && it.height == target.height } == true -> scaledTo!!
            else -> Bitmap.createScaledBitmap(source, target.width, target.height, true).also { scaledFrom = source; scaledTo = it }
        }
        val tileSource = liveSource?.takeIf { it.bitmap === scaled } ?: BitmapTileSource(scaled).also { liveSource = it }
        val previewParams = params.copy(geometry = params.geometry.scaled(full, target), primaries = Primaries.of(source.colorSpace))
        val size = previewParams.geometry.outputSize(tileSource.size)
        val spatial = sliderTables.spatial(previewParams.spatial, size)
        val local = sliderTables.local(previewParams.sliders, previewParams.local, tileSource.size, analysis.edge)
        val filter = filters.uniforms(previewParams.filter, tileSource.size, local.analysis)
        val frame = Frame(previewParams, sliderTables.uniforms(previewParams.sliders, previewParams.primaries), spatial, local, filter, tileSource.size, size)
        val limit = tileLimit(previewParams.geometry, maxTextureSize - 2 * (spatial.margin + frame.preMargin))
        if (limit < maxOf(size.width, size.height)) {
            // Too large for one texture (a huge preview size): take the tiled path, which keeps nothing.
            if (display) return null
            return LiveResult(renderPreview(source, params, longEdge), size, LiveStats((System.nanoTime() - started) / 1e6f, 0f, 0, 0))
        }
        val space = source.colorSpace?.takeIf { it is ColorSpace.Rgb } ?: ColorSpace.get(ColorSpace.Named.SRGB)
        val bitmap = if (display) null else (ring?.takeIf { it.fits(size.width, size.height, space, scaled.hasAlpha()) }
            ?: Ring(size.width, size.height, space, scaled.hasAlpha()).also { ring = it }).take()
        val buffer = if (display) null else liveBuffer?.takeIf { it.capacity() == size.width * size.height * 4 }
            ?: ByteBuffer.allocateDirect(size.width * size.height * 4).order(ByteOrder.nativeOrder()).also { liveBuffer = it }
        cache = liveCache
        pooling = true
        liveNames.clear()
        drawnCount = 0
        reusedCount = 0
        var readStart = 0L
        scoped {
            try {
                val keys = HashMap<String, Long>()
                val guides = if ("local" in frame.active || "definition" in frame.active || "gym" in frame.active) {
                    (if (draft) keptGuides(tileSource, frame, keys) else null) ?: analyse(tileSource, frame, keys)
                } else emptyMap()
                try {
                    renderTile(tileSource, frame, guides, PixelRect(0, 0, size.width, size.height), false, keys, buffer, display)
                } finally {
                    guides.values.forEach { release(it) }
                }
                liveCache.retainOnly(liveNames).forEach { delete(it.texture) }
                readStart = System.nanoTime()
                if (buffer != null && bitmap != null) {
                    buffer.rewind()
                    bitmap.copyPixelsFromBuffer(buffer)
                }
            } catch (e: Throwable) {
                // A failed render leaves unknown state behind: keep nothing of it.
                pooling = false
                cache = null
                dropLiveState()
                throw e
            } finally {
                cache = null
                pooling = false
            }
        }
        if (display && displayFailure != null) {
            // The surface was lost or refused the frame: let go of it, the caller draws a bitmap instead.
            detachDisplay()
            return null
        }
        val end = System.nanoTime()
        return LiveResult(bitmap, size, LiveStats((end - started) / 1e6f, (end - readStart) / 1e6f, drawnCount, reusedCount))
    }

    /**
     * Draws [texture] (the finished picture, row 0 on top) to the display surface, upside down because the
     * default framebuffer has row 0 at the bottom, and swaps. Scales if the surface does not have the picture's
     * size yet (a change of size reaches the surface one frame late). Sets [displayFailure] instead of throwing.
     */
    private fun present(texture: Int) {
        val ws = windowSurface
        if (ws == EGL14.EGL_NO_SURFACE) {
            displayFailure = "the display surface is gone"
            return
        }
        if (!EGL14.eglMakeCurrent(display, ws, ws, context)) {
            displayFailure = "eglMakeCurrent on the display surface failed: 0x" + Integer.toHexString(EGL14.eglGetError())
            EGL14.eglMakeCurrent(display, surface, surface, context)
            return
        }
        try {
            val size = IntArray(1)
            EGL14.eglQuerySurface(display, ws, EGL14.EGL_WIDTH, size, 0)
            val width = size[0]
            EGL14.eglQuerySurface(display, ws, EGL14.EGL_HEIGHT, size, 0)
            val height = size[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, width, height)
            GLES30.glUseProgram(blit)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            uniform1i(blit, "u_src", 0)
            uniform2f(blit, "u_size", width.toFloat(), height.toFloat())
            GLES30.glBindVertexArray(vao)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            val glError = GLES30.glGetError()
            if (glError != GLES30.GL_NO_ERROR) displayFailure = "GL error 0x" + Integer.toHexString(glError) + " drawing to the display"
            else if (!EGL14.eglSwapBuffers(display, ws)) {
                displayFailure = "eglSwapBuffers failed: 0x" + Integer.toHexString(EGL14.eglGetError())
            }
        } finally {
            EGL14.eglMakeCurrent(display, surface, surface, context)
        }
    }

    /** Frees everything the live preview keeps: its cache, the pool of textures and the buffers. */
    fun releasePreviewCaches() {
        cache = null
        pooling = false
        dropLiveState()
        liveBuffer = null
        ring = null
        zeroes = null
    }

    private fun dropLiveState() {
        liveCache.clear().forEach { delete(it.texture) }
        lastKeys.clear()
        analysisSpare = emptyList()
        photoSpare = emptyList()
        drainPool()
        scaledFrom = null
        scaledTo = null
        liveSource = null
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
        // Only a measuring session reads a pass's chunk out of a larger texture; it sets this after the common ones.
        uniform2i(program, "u_fetch", 0, 0)
        uploadTone(program, frame.tone)
        uniform1f(program, "u_ditherAmount", params.dither)
        uniform3fv(program, "u_luma", params.primaries.lumaWeights)
        uniform1f(program, "u_amount", spatial.amount)
        uniform1f(program, "u_limit", spatial.limit)
        uniform1f(program, "u_sigma", spatial.sigma)
        uniform1i(program, "u_mode", spatial.vignetteMode)
        uniform1f(program, "u_strength", spatial.strength)
        uniform1f(program, "u_r0", spatial.r0)
        uniform1f(program, "u_r1", spatial.r1)
        uniform2i(program, "u_full", frame.output.width, frame.output.height)
        uniform3fv(program, "u_k", frame.local.noiseK)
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
     * last read except those in [keep], and [extra] sets uniforms on top of the common and pass ones. With [keys]
     * given (the live preview) only what [keep] needs and the live cache does not have is drawn, see [runLive].
     */
    private fun runChain(
        run: List<PassDef>, textures: MutableMap<String, Int>, keep: Set<String>, w: Int, h: Int, first: String,
        frame: Frame, keys: MutableMap<String, Long>? = null, extra: (Int) -> Unit,
    ) {
        val reads = resolve(run, textures.keys.toSet(), first)
        val steps = run.mapIndexed { i, pass ->
            Step(pass, reads[i], w, h) {
                commonUniforms(pass.program, frame)
                passUniforms(pass, frame)
                extra(pass.program)
            }
        }
        if (keys != null) {
            analysisSpare = runLive(steps, textures, keep, keys, photoSpare, "an:")
            return
        }
        val lastRead = HashMap<String, Int>()
        reads.forEachIndexed { i, r -> r.values.forEach { lastRead[it] = i } }
        steps.forEachIndexed { i, step ->
            val name = step.pass.name
            textures[name] = drawStep(step, textures, "an:")
            for ((input, last) in lastRead) {
                if (last == i && input !in keep && input != name) textures.remove(input)?.let { release(it) }
            }
            if (name !in lastRead && name !in keep) textures.remove(name)?.let { release(it) } // nobody reads it
        }
    }

    /** One pass of a chain, ready to be drawn: what each sampler reads, the size and the uniforms. */
    private class Step(val pass: PassDef, val reads: Map<String, String>, val w: Int, val h: Int, val setup: () -> Unit)

    /** Draws [step] into a new texture; [traced] is the prefix of its name in the trace. */
    private fun drawStep(step: Step, textures: Map<String, Int>, traced: String): Int {
        val target = if (step.pass.name == "output") texture(step.w, step.h, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, null)
        else target(step.pass, step.w, step.h)
        draw(step.pass.program, step.reads.map { (sampler, name) -> sampler to textures.getValue(name) }, target, step.w, step.h, step.setup)
        if (step.pass.name != "output") trace?.invoke(traced + step.pass.name, step.w, step.h, readFloat(0, 0, step.w, step.h))
        drawnCount++
        return target
    }

    /**
     * Runs the chain [steps] for the live preview: draws only the passes whose results lead to [goals] and are not in
     * the live cache, and leaves the textures of the goals in [textures]. [keys] holds the keys of the inputs and
     * gets those of the passes. What stays in the cache for the next render is what [planChain] calls steady, before
     * the ends of the stages, before all other results. [spare] are passes of the other chain whose results may go for
     * them; the return value names those of this chain.
     */
    private fun runLive(
        steps: List<Step>, textures: MutableMap<String, Int>, goals: Set<String>, keys: MutableMap<String, Long>,
        spare: List<String>, traced: String,
    ): List<String> {
        val live = checkNotNull(cache) { "the live cache is off" }
        val names = steps.map { it.pass.name }
        val changed = BooleanArray(steps.size)
        steps.forEachIndexed { i, step ->
            val name = names[i]
            liveNames += name
            val key = passSeed(name, step.pass.program, step.w, step.h, step.reads, keys)?.let { passKey(it, step.setup) }
            if (key != null) keys[name] = key else keys.remove(name)
            changed[i] = key == null || lastKeys[name] != key
            if (key != null) lastKeys[name] = key else lastKeys.remove(name)
            if (live.peek(name)?.key != key) live.take(name)?.let { delete(it.texture) }
        }
        // Every entry left of these passes was made with the present key.
        val plan = planChain(names, steps.map { it.reads.values }, goals, cached = { live.peek(names[it]) != null }, changed = { changed[it] })
        plan.reused.forEach { textures[it] = live.peek(it)!!.texture }
        reusedCount += plan.reused.size
        steps.forEachIndexed { i, step ->
            if (!plan.draw[i]) return@forEachIndexed
            val name = names[i]
            val texture = drawStep(step, textures, traced)
            textures[name] = texture
            val key = keys[name]
            if (key != null && (name in plan.steady || name in STAGE_ENDS)) {
                val bytes = textureBytes(texture)
                val (ends, others) = (plan.spareAfter(i) + spare).partition { it in STAGE_ENDS }
                live.makeRoom(bytes, if (name in plan.steady) others + ends else others).forEach { gone ->
                    textures.values.remove(gone.texture)
                    delete(gone.texture)
                }
                live.offer(name, PassCache.Entry(key, texture, bytes))
            }
            for ((input, last) in plan.lastRead) {
                if (last != i || input !in names || input in goals) continue
                val read = textures.remove(input) ?: continue
                // Room nobody needs is used as well: a slider further up then starts from there.
                val inputKey = keys[input]
                val kept = !live.owns(read) && inputKey != null && live.offer(input, PassCache.Entry(inputKey, read, textureBytes(read)))
                if (!kept) release(read)
            }
        }
        return plan.spareAfter(steps.lastIndex)
    }

    private fun textureBytes(texture: Int): Long = textureInfo.getValue(texture).bytes

    /**
     * The guide textures (`guide_local`, `guide_definition`): the source goes through the chunk passes in pieces of
     * `chunk` pixels and is averaged to the analysis size, then the analysis passes of `chain.json` turn that into
     * the guides. The result does not depend on the pieces, so tiles, preview and export share the same guide.
     * With the live cache on and [keys] given, what is unchanged since the last render is taken from the cache.
     */
    private fun analyse(
        source: TileSource,
        frame: Frame,
        keys: MutableMap<String, Long>? = null,
        measure: Boolean = false,
        chunks: MeasureSession? = null,
    ): Map<String, Int> {
        requireFloatTargets()
        val size = source.size
        val (aw, ah) = frame.local.analysis.let { it.width to it.height }
        val first = passes.filter { it.name in analysis.chunkPasses }
        val live = cache
        val before = liveNames.toSet()
        // The key of the summed analysis image: the pixels and the uniforms of the chunk passes.
        var accKey: Long? = null
        if (live != null && keys != null && source.identity != 0L) {
            accKey = accumulatorKey(source.identity, aw, ah, analysis.chunk, first.map { pass ->
                pass.name to passKey(KeyHash()) {
                    commonUniforms(pass.program, frame)
                    passUniforms(pass, frame)
                    uniform2i(pass.program, "u_srcOrigin", 0, 0)
                }
            })
            liveNames += "an:acc"
            // The uploaded chunks stay while the analysis is on: an Exposure step sums the image anew but not from new pixels.
            chunks(size).forEach { liveNames += chunkName(it.left, it.top) }
        }
        val acc = if (accKey != null) {
            live!!.reuseOrDraw("an:acc", accKey, force = true, free = ::delete, bytesOf = ::textureBytes, onReuse = { reusedCount++ }) {
                accumulate(source, frame, first, aw, ah, live)
            }
        } else {
            if (chunks != null) sessionSum(source, frame, first, aw, ah, chunks) else accumulate(source, frame, first, aw, ah, null)
        }
        // The measure image of Auto needs the tone pass of the analysis (stage `detail`) and keeps its result.
        val active = if (measure) frame.active + "detail" else frame.active
        val run = analysis.passes.filter { runs(it, active) }
        val textures = hashMapOf("analysis" to acc)
        val keep = if (measure) GUIDES + MEASURE else GUIDES
        if (keys != null) {
            if (accKey != null) keys["analysis"] = accKey else keys.remove("analysis")
        }
        runChain(run, textures, keep, aw, ah, "source", frame, keys) { program ->
            uniform2i(program, "u_srcOrigin", 0, 0)
            uniform2i(program, "u_srcSize", aw, ah)
        }
        val guides = textures.filterKeys { it in keep }
        textures.filterKeys { it !in keep }.values.forEach { release(it) }
        checkError("analysis")
        if (live != null && keys != null) {
            analysisNames = liveNames - before
            analysedAt = System.nanoTime()
            analysedSource = source.identity
        }
        return guides
    }

    /**
     * The passes of the last live analysis, and of the last live run over the photo, whose results only fill free
     * room. Each chain takes this room from the other for what it needs on every step.
     */
    private var analysisSpare: List<String> = emptyList()
    private var photoSpare: List<String> = emptyList()

    /** What the last analysis of the live preview left in the cache, and when and from which pixels it was made. */
    private var analysisNames: Set<String> = emptySet()
    private var analysedAt = 0L
    private var analysedSource = 0L

    /**
     * The guides of the last analysis for a draft render, when they are still in the live cache, made from the same
     * pixels and at most [GUIDE_REFRESH_MS] old; null when the analysis has to run. Each guide keeps the key it was
     * made with, so every pass that reads it is keyed by what it really read and a later exact render draws anew.
     */
    private fun keptGuides(source: TileSource, frame: Frame, keys: MutableMap<String, Long>): Map<String, Int>? {
        val live = cache ?: return null
        if (source.identity == 0L || source.identity != analysedSource) return null
        if (System.nanoTime() - analysedAt > GUIDE_REFRESH_MS * 1_000_000L) return null
        val wanted = analysis.passes.filter { it.name in GUIDES && runs(it, frame.active) }.map { it.name }
        val kept = wanted.associateWith { live.peek(it) ?: return null }
        liveNames += analysisNames
        kept.forEach { (name, entry) -> keys[name] = entry.key }
        reusedCount += kept.size
        return kept.mapValues { it.value.texture }
    }

    /** The pieces of [size] the analysis reads the source in. */
    private fun chunks(size: PixelSize): List<PixelRect> = buildList {
        for (y0 in 0 until size.height step analysis.chunk) {
            for (x0 in 0 until size.width step analysis.chunk) {
                add(PixelRect(x0, y0, minOf(analysis.chunk, size.width - x0), minOf(analysis.chunk, size.height - y0)))
            }
        }
    }

    /**
     * The source summed to the analysis size: each piece goes through [first] (the chunk passes) and is added to the
     * accumulator. With [live], the uploaded piece is kept in the cache, so a change of the chunk passes (Exposure,
     * Warmth, Tint, Black Point) reads no pixels from the source again.
     */
    private fun accumulate(
        source: TileSource, frame: Frame, first: List<PassDef>, aw: Int, ah: Int, live: PassCache?,
        session: MeasureSession? = null,
    ): Int {
        val size = source.size
        var acc = texture(aw, ah, GLES30.GL_RGBA32F, GLES30.GL_FLOAT, zeroes(aw * ah * 16))
        for (rect in chunks(size)) {
            val x0 = rect.left
            val y0 = rect.top
            val origin = { program: Int -> uniform2i(program, "u_srcOrigin", x0, y0) }
            // With the source in one texture, the first chunk pass reads its chunk from there.
            val head = first.first()
            val fromWhole = { program: Int ->
                origin(program)
                if (program == head.program) uniform2i(program, "u_fetch", x0, y0)
            }
            // The chunk after the chunk passes, and whether it is only this sum's (else the session keeps it).
            val result: Int
            val own: Boolean
            if (session != null && session.keepLinear) {
                val linear = linearChunk(source, frame, head, rect, session, origin, fromWhole)
                val rest = first.drop(1).filterNot { changesNothing(it, frame) }
                if (rest.isEmpty()) {
                    result = linear
                    own = false
                } else {
                    val textures = hashMapOf(first.first().name to linear)
                    runChain(rest, textures, setOf(rest.last().name), rect.width, rect.height, first.first().name, frame, extra = origin)
                    result = textures.remove(rest.last().name)!!
                    textures.values.forEach { release(it) }
                    own = true
                }
            } else {
                val whole = if (session != null) wholeSource(source, session) else 0
                val piece = if (live != null && source.identity != 0L) {
                    live.reuseOrDraw(chunkName(x0, y0), regionKey(source.identity, rect), force = true, free = ::delete, bytesOf = ::textureBytes) { upload(source, rect) }
                } else if (whole != 0) {
                    whole
                } else if (session != null) {
                    session.uploads.getOrPut(rect) { upload(source, rect).also { measureChunks += it } }
                } else {
                    upload(source, rect)
                }
                val textures = hashMapOf("source" to piece)
                runChain(first, textures, setOf(first.last().name), rect.width, rect.height, "source", frame, extra = if (whole != 0) fromWhole else origin)
                result = textures.remove(first.last().name)!!
                textures.values.forEach { release(it) }
                own = true
            }
            val next = texture(aw, ah, GLES30.GL_RGBA32F, GLES30.GL_FLOAT, null)
            draw(analysis.accumulate, listOf("u_src" to result, "u_acc" to acc), next, aw, ah) {
                uniform2i(analysis.accumulate, "u_chunk", x0, y0)
                uniform2i(analysis.accumulate, "u_srcSize", size.width, size.height)
            }
            trace?.invoke("an:acc_${x0}_$y0", aw, ah, readFloat(0, 0, aw, ah))
            if (own) delete(result)
            delete(acc)
            acc = next
        }
        // Every chunk is kept in its linear form now: the source texture has done its work.
        if (session != null && session.keepLinear && session.whole != 0) {
            measureChunks -= session.whole
            delete(session.whole)
            session.whole = 0
        }
        drawnCount++
        return acc
    }

    /**
     * The whole source of a measuring session in one texture, uploaded straight from the bitmap on first use; 0 when
     * the source cannot be read that way (see [BitmapTileSource.whole]) or is larger than a texture may be.
     */
    private fun wholeSource(source: TileSource, session: MeasureSession): Int {
        if (session.whole != 0 || !session.wholeFits) return session.whole
        val bitmap = (source as? BitmapTileSource)?.whole
        if (!measureShortcuts || bitmap == null || maxOf(bitmap.width, bitmap.height) > maxTextureSize) {
            session.wholeFits = false
            return 0
        }
        sourceUploads++
        val tex = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, bitmap.width, bitmap.height)
        // The stored bytes of an opaque ARGB_8888 bitmap are R, G, B, A: the driver copies them without a detour.
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        textureInfo[tex] = TexInfo(bitmap.width, bitmap.height, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE)
        scope?.opened(tex)
        checkError("upload of the whole source")
        measureChunks += tex
        session.whole = tex
        return tex
    }

    /**
     * The chunk [rect] after [head], the first chunk pass, which a measuring session keeps: drawn from the upload
     * the first time, and again only if a measure image comes with other uniforms for that pass.
     */
    private fun linearChunk(
        source: TileSource, frame: Frame, head: PassDef, rect: PixelRect, session: MeasureSession,
        origin: (Int) -> Unit, fromWhole: (Int) -> Unit,
    ): Int {
        val key = passKey(KeyHash()) {
            commonUniforms(head.program, frame)
            passUniforms(head, frame)
            origin(head.program)
        }
        session.linear[rect]?.let { kept ->
            if (kept.key == key) return kept.texture
            session.linear.remove(rect)
            measureChunks -= kept.texture
            delete(kept.texture)
        }
        val whole = wholeSource(source, session)
        val textures = hashMapOf("source" to if (whole != 0) whole else upload(source, rect))
        runChain(listOf(head), textures, setOf(head.name), rect.width, rect.height, "source", frame, extra = if (whole != 0) fromWhole else origin)
        val texture = textures.remove(head.name)!!
        textures.values.forEach { release(it) }
        measureChunks += texture
        session.linear[rect] = LinearChunk(key, texture)
        return texture
    }

    /**
     * True when the chunk pass [pass] hands on its input bit for bit with the uniforms of [frame], so a measuring
     * session need not draw it: the exposure pass without Exposure, Black Point, Warmth and Tint reads half floats
     * and writes the same half floats. Never while a [trace] wants to see every pass.
     */
    private fun changesNothing(pass: PassDef, frame: Frame): Boolean =
        trace == null && pass.name == "exposure" && sliderTables.exposurePassIsIdle(frame.tone)

    /**
     * Draws the tile [t]. With [live] (a direct buffer of the tile's size) the result is read into it, premultiplied,
     * and the live cache is used, with [keys] holding the keys of the guides and of everything drawn on the way.
     * Without it the result goes into [scratch] (at least the tile's size, reused tile after tile) or a new buffer.
     */
    private fun renderTile(
        source: TileSource, frame: Frame, guides: Map<String, Int>, t: PixelRect, keepLinear: Boolean,
        keys: MutableMap<String, Long>? = null, live: ByteBuffer? = null, display: Boolean = false, scratch: ByteBuffer? = null,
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
        val sourceKey = if (cache != null && keys != null && source.identity != 0L) {
            regionKey(source.identity, region)
        } else null
        val src = sourceTexture(source, region, sourceKey)
        if (sourceKey != null && keys != null) keys["source"] = sourceKey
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
        val textures = HashMap<String, Int>().apply { put("source", src); putAll(guides) }
        var w = region.width
        var h = region.height
        var linear: FloatArray? = null
        val steps = run.mapIndexed { i, pass ->
            if (pass.name == "geometry") {
                w = area.width
                h = area.height
            }
            Step(pass, reads[i], w, h) {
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
                // Set on every pass of every render, as the program keeps the value of the last one.
                uniform1i(program, "u_premul", if (live != null || display) 1 else 0)
            }
        }
        if (keys != null) {
            photoSpare = runLive(steps, textures, setOf("output"), keys, analysisSpare, "t:")
        } else {
            // Each result is freed after the last pass that reads it, as a 50 MP export renders many tiles.
            val lastRead = HashMap<String, Int>()
            reads.forEachIndexed { i, r -> r.values.forEach { lastRead[it] = i } }
            steps.forEachIndexed { i, step ->
                // The attachment still holds the result before step 15.
                if (step.pass.name == "output" && keepLinear) linear = readFloat(t.left - area.left, t.top - area.top, t.width, t.height)
                textures[step.pass.name] = drawStep(step, textures, "t:")
                for ((name, last) in lastRead) {
                    if (last == i && name !in guides) textures.remove(name)?.let { release(it) }
                }
            }
        }
        val out: ByteBuffer
        if (display) {
            // Zero copy: the picture goes from its texture to the display surface, nothing is read back.
            // The screen takes the frame only when the GPU has finished it: the window draws the surface as a texture
            // and would otherwise wait in its own frame for all the passes above, and stutter with a long chain.
            GLES30.glFinish()
            present(textures.getValue("output"))
            out = ByteBuffer.allocate(0)
        } else {
            out = live ?: scratch ?: ByteBuffer.allocateDirect(t.width * t.height * 4).order(ByteOrder.nativeOrder())
            out.clear()
            GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 1)
            GLES30.glReadPixels(t.left - area.left, t.top - area.top, t.width, t.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, out)
        }
        textures.filterKeys { it !in guides }.values.forEach { release(it) }
        checkError("render")
        return out to linear
    }

    /** The source texture of [region]: kept by the live cache under [key] while the pixels stay the same, else uploaded. */
    private fun sourceTexture(source: TileSource, region: PixelRect, key: Long?): Int {
        val live = cache
        val upload = { upload(source, region) }
        if (live == null || key == null) return upload()
        liveNames += "source"
        return live.reuseOrDraw("source", key, force = true, free = ::delete, bytesOf = ::textureBytes, onReuse = { reusedCount++ }, draw = upload)
    }

    /** How many textures this renderer holds (results, the pool, the live cache); 0 after a render that failed. */
    internal val textureCount: Int get() = textureInfo.size

    /** Counts the uploads of source pixels (a chunk or a tile), for the tests of what the live preview keeps. */
    internal var sourceUploads = 0
        private set

    /** Uploads the pixels of [region] as an RGBA8 texture. */
    private fun upload(source: TileSource, region: PixelRect): Int {
        sourceUploads++
        return texture(region.width, region.height, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE, source.readRgba8(region))
    }

    /** Set once the check has passed; the GPU does not change while the context lives. */
    private var floatTargetsChecked = false

    /** The float targets of the analysis need EXT_color_buffer_float (core in OpenGL ES 3.2). */
    private fun requireFloatTargets() {
        if (floatTargetsChecked) return
        val version = GLES30.glGetString(GLES30.GL_VERSION) ?: ""
        val minor = Regex("""OpenGL ES (\d+)\.(\d+)""").find(version)?.destructured?.let { (a, b) -> a.toInt() * 100 + b.toInt() }
        val extensions = GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: ""
        if ((minor ?: 0) < 302 && "GL_EXT_color_buffer_float" !in extensions) {
            throw RenderException("this GPU cannot draw to 32-bit float textures (EXT_color_buffer_float is missing), which Shadows, Brilliance and Definition need; set them to 0")
        }
        floatTargetsChecked = true
    }

    /** Zeroes for a new accumulator texture; never written to, so one buffer serves every frame. */
    private var zeroes: ByteBuffer? = null

    private fun zeroes(bytes: Int): ByteBuffer =
        (zeroes?.takeIf { it.capacity() == bytes } ?: ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).also { zeroes = it })
            .also { it.rewind() }

    private fun uploadTone(program: Int, t: ToneUniforms) {
        uniform1f(program, "u_blackPoint", t.blackPoint)
        uniform1f(program, "u_ev", t.ev)
        uniform1i(program, "u_stages", t.stages)
        uniform4fv(program, "u_curve", t.curve)
        uniform4fv(program, "u_chroma", t.chroma)
        uniform1f(program, "u_brightness", t.brightness)
        uniform1f(program, "u_contrast", t.contrast)
        uniform3fv(program, "u_wbGain", t.wbGain)
        uniform1f(program, "u_saturation", t.saturation)
        uniform3fv(program, "u_vibrance", t.vibrance)
        // The matrices are row-major here and column-major in GL: transpose on upload.
        uniformMatrix3(program, "u_clipTo", t.clipTo)
        uniformMatrix3(program, "u_clipFrom", t.clipFrom)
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
        checkError { "draw of program $program with ${inputs.size} inputs ${inputs.joinToString { it.first }}" }
    }

    private class TexInfo(val width: Int, val height: Int, val internal: Int, val type: Int) {
        val bytes: Long get() = width.toLong() * height * when (internal) {
            GLES30.GL_RGBA32F -> 16
            GLES30.GL_RGBA16F -> 8
            else -> 4
        }
    }

    /** Every texture this renderer made and still has, for the pool and for the size of the live caches. */
    private val textureInfo = HashMap<Int, TexInfo>()

    /**
     * Textures that were freed during the live preview and wait to be drawn into again: the next render
     * needs the same sizes, and a new texture is a new allocation in the driver. Empty outside the live
     * preview, so the export frees at once.
     */
    private val pool = HashMap<List<Int>, ArrayDeque<Int>>()
    private var pooling = false
    private var pooledBytes = 0L

    /** The textures the render in progress made; null outside a render. See [scoped]. */
    private var scope: TextureScope? = null

    /**
     * Runs one render: when it fails, the textures it made and did not free (a pass in flight, a result waiting for
     * its last reader) are freed and the error goes on. A render inside another one shares the outer scope.
     */
    private fun <T> scoped(block: () -> T): T {
        if (scope != null) return block()
        val own = TextureScope()
        scope = own
        try {
            return own.guard(free = ::destroy, block = block)
        } finally {
            scope = null
        }
    }

    /** A texture read with nearest filtering only: the shaders make their own interpolation from texelFetch. */
    private fun texture(w: Int, h: Int, internal: Int, type: Int, data: ByteBuffer?): Int {
        if (data == null && pooling) {
            pool[listOf(w, h, internal, type)]?.removeFirstOrNull()?.let { reused ->
                pooledBytes -= textureInfo.getValue(reused).bytes
                scope?.opened(reused)
                return reused
            }
        }
        val tex = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
        val filter = GLES30.GL_NEAREST
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internal, w, h, 0, GLES30.GL_RGBA, type, data)
        textureInfo[tex] = TexInfo(w, h, internal, type)
        scope?.opened(tex)
        return tex
    }

    /** An empty target for the result of [pass]: RGBA16F, or RGBA32F for a pass that asks for it. */
    private fun target(pass: PassDef, w: Int, h: Int): Int =
        if (pass.f32) texture(w, h, GLES30.GL_RGBA32F, GLES30.GL_FLOAT, null)
        else texture(w, h, GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT, null)

    /** Frees [texture], or keeps it in the pool while the live preview runs. */
    private fun delete(texture: Int) {
        scope?.closed(texture)
        val info = textureInfo[texture]
        if (pooling && info != null && pooledBytes + info.bytes <= POOL_BYTES) {
            pool.getOrPut(listOf(info.width, info.height, info.internal, info.type)) { ArrayDeque() }.addLast(texture)
            pooledBytes += info.bytes
            return
        }
        destroy(texture)
    }

    /** Really frees [texture]. */
    private fun destroy(texture: Int) {
        textureInfo.remove(texture)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    /** Frees a texture the live caches might own: the cache frees its own when it drops them. */
    private fun release(texture: Int) {
        if (cache?.owns(texture) != true && texture !in measureChunks) delete(texture)
    }

    /** Really frees everything the pool holds. */
    private fun drainPool() {
        for (queue in pool.values) for (t in queue) {
            textureInfo.remove(t)
            GLES30.glDeleteTextures(1, intArrayOf(t), 0)
        }
        pool.clear()
        pooledBytes = 0
    }

    private fun program(vertex: String, fragment: String, name: String): Int {
        fun compile(kind: Int, source: String): Int {
            val shader = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, it, 0) }[0]
            if (ok == 0) {
                val log = GLES30.glGetShaderInfoLog(shader)
                GLES30.glDeleteShader(shader)
                throw RenderException("$name: $log")
            }
            return shader
        }
        val program = GLES30.glCreateProgram()
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = try {
            compile(GLES30.GL_FRAGMENT_SHADER, fragment)
        } catch (e: RenderException) {
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteProgram(program)
            throw e
        }
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        // Linked, the program keeps what it needs: the shader objects can go.
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val ok = IntArray(1).also { GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, it, 0) }[0]
        if (ok == 0) {
            val log = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw RenderException("$name: $log")
        }
        return program
    }

    private val locations = HashMap<Int, HashMap<String, Int>>()

    /** The location of [name] in [program], asked from the driver once; null when the program does not use it. */
    private fun location(program: Int, name: String): Int? =
        locations.getOrPut(program) { HashMap() }.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }.takeIf { it >= 0 }

    /**
     * While [dry], the uniform functions only mix the names and values of the uniforms the program uses into
     * [dryKey] and do not call OpenGL: running the setup of a pass dry gives the key under which its result
     * can be reused ([passKey]).
     */
    private var dry = false
    private var dryKey = KeyHash()

    private fun uniform1i(program: Int, name: String, v: Int) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(v) else GLES30.glUniform1i(at, v)
    }

    private fun uniform1f(program: Int, name: String, v: Float) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(v) else GLES30.glUniform1f(at, v)
    }

    private fun uniform2f(program: Int, name: String, x: Float, y: Float) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(x).mix(y) else GLES30.glUniform2f(at, x, y)
    }

    private fun uniform2i(program: Int, name: String, x: Int, y: Int) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(x).mix(y) else GLES30.glUniform2i(at, x, y)
    }

    private fun uniform3fv(program: Int, name: String, v: FloatArray) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(v) else GLES30.glUniform3fv(at, 1, v, 0)
    }

    /** A `vec4` array: [v] holds four floats per element. */
    private fun uniform4fv(program: Int, name: String, v: FloatArray) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(v) else GLES30.glUniform4fv(at, v.size / 4, v, 0)
    }

    /** A row-major 3 x 3 matrix, transposed on upload. */
    private fun uniformMatrix3(program: Int, name: String, v: FloatArray) {
        val at = location(program, name) ?: return
        if (dry) dryKey.mix(name).mix(v) else GLES30.glUniformMatrix3fv(at, 1, true, v, 0)
    }

    /** The key of a pass: [seed] (what it reads) and the uniforms that [setup] sets, which is run dry. */
    private inline fun passKey(seed: KeyHash, setup: () -> Unit): Long {
        dryKey = seed
        dry = true
        try {
            setup()
        } finally {
            dry = false
        }
        return seed.value
    }

    /** Sets a uniform by the type of its value: `Int`, `Float`, or a `FloatArray` (2 floats a `vec2`, 3 a `vec3`, more a float array). */
    private fun uniform(program: Int, name: String, value: Any) {
        val at = location(program, name) ?: return
        if (dry) {
            dryKey.mix(name)
            when (value) {
                is Int -> dryKey.mix(value)
                is Float -> dryKey.mix(value)
                is FloatArray -> dryKey.mix(value)
            }
            return
        }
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

    /** [checkError] for the hot path: the message is built only when there is an error. */
    private inline fun checkError(what: () -> String) {
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) throw RenderException("${what()}: GL error 0x${error.toString(16)}")
    }

    override fun close() {
        detachDisplay()
        releaseEgl()
    }

    /** Destroys the pbuffer, the context and the display connection, whichever of them exist. */
    private fun releaseEgl() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (::surface.isInitialized) EGL14.eglDestroySurface(display, surface)
        if (::context.isInitialized) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }
}

private fun AssetManager.readText(path: String): String = open(path).use { it.readBytes().decodeToString() }
