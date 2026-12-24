// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus

import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.EditState
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.core.render.FilterKeys
import de.wg.fructus.core.render.FilterModel
import de.wg.fructus.core.render.FilterParams
import de.wg.fructus.core.render.Geometry
import de.wg.fructus.core.render.LocalSliders
import de.wg.fructus.core.render.PixelRect
import de.wg.fructus.core.render.PointSliders
import de.wg.fructus.core.render.RenderParams
import de.wg.fructus.core.render.SpatialSliders

/**
 * Slider values to render parameters. The point sliders (Black Point, Exposure, Brightness,
 * Contrast, Highlights, Shadows -, Saturation, Vibrance, Warmth, Tint) pass their values on; the
 * renderer turns them into shader numbers with the scales measured on the reference phone
 * (`core/render/.../shader/sliders.json`, `SliderMapping.kt`). Saturation +, Warmth and Tint are
 * provisional until M3b. The spatial sliders Sharpness (0 to 100) and Vignette (-100 to 100) pass
 * their values on too; their passes read the size of the output, so the preview at 2048 px and the
 * export look alike and the vignette follows the crop. The local sliders have shaders now: Shadows above 0
 * (carried in [PointSliders.shadows]), Brilliance, Clarity (the Definition of the chain; the key of the tool is
 * stable, so it keeps its name) and Noise pass their values on as [LocalSliders]; their guides come from the
 * whole source at a fixed analysis size, so the preview and a tiled export look the same.
 *
 * The filter passes its key and strength on; a key this build does not know (from a draft of a newer build)
 * maps to no filter, so the image renders without it.
 *
 * [source] is the decoded source before the turns. The geometry is the edit's turns, mirror,
 * angle and crop in whole pixels of that source ([de.wg.fructus.core.edit.Crop.pixels], T-RES-1).
 * With [angleAndCrop] false only turns and mirror are mapped: the crop view draws the angle and
 * the frame itself, over the whole turned image.
 */
fun EditState.toRenderParams(source: ImageSize, angleAndCrop: Boolean = true): RenderParams = RenderParams(
    sliders = PointSliders(
        exposure = this[Adjustment.EXPOSURE],
        blackPoint = this[Adjustment.BLACK_POINT],
        brightness = this[Adjustment.BRIGHTNESS],
        contrast = this[Adjustment.CONTRAST],
        highlights = this[Adjustment.HIGHLIGHTS],
        shadows = this[Adjustment.SHADOWS],
        saturation = this[Adjustment.SATURATION],
        vibrance = this[Adjustment.VIBRANCE],
        warmth = this[Adjustment.WARMTH],
        tint = this[Adjustment.TINT],
    ),
    spatial = SpatialSliders(
        sharpness = this[Adjustment.SHARPNESS],
        vignette = this[Adjustment.VIGNETTE],
    ),
    local = LocalSliders(
        brilliance = this[Adjustment.BRILLIANCE],
        definition = this[Adjustment.CLARITY],
        noise = this[Adjustment.NOISE],
    ),
    filter = filter?.takeIf { it in FilterKeys.ALL }?.let { FilterParams(it, filterStrength) } ?: FilterParams(),
    geometry = if (!angleAndCrop) Geometry(crop.quarterTurns, crop.mirror) else {
        val upright = crop.upright(source)
        val p = crop.pixels(upright)
        val whole = p.left == 0 && p.top == 0 && p.width == upright.width && p.height == upright.height
        Geometry(
            crop.quarterTurns, crop.mirror,
            if (whole && crop.angleTenths == 0) null else PixelRect(p.left, p.top, p.width, p.height),
            crop.angleDegrees,
        )
    },
)

/** True while a filter that computes light and colour itself takes the place of what Auto set. */
val EditState.replacesAuto: Boolean get() = filter in FilterKeys.COMPUTED && filterStrength > 0

/** What the slider of [tool] shows: its value or, while [replacesAuto], the person's part, which lies on top of the filter. */
fun EditState.shown(tool: Adjustment): Int = if (replacesAuto) hand(tool).coerceIn(tool.range) else this[tool]

/** The edit after the slider of [tool] was moved to [value], in the sense of [shown]. */
fun EditState.withShown(tool: Adjustment, value: Int): EditState =
    if (replacesAuto) withParts(tool, value.coerceIn(tool.range), auto(tool)) else with(tool, value)

/**
 * The edit as it is rendered with a filter that computes sliders for the photo ([de.wg.fructus.core.render.FilterModel]):
 * with the filter strength, [values] (keys of [Adjustment]) take the place of the part Auto set, so that light and
 * colour are not corrected twice; what the person moved by hand comes on top. At 0 the result is the edit without the
 * filter. Only the render parameters are made from the result; the person's edit stays as it is.
 */
fun EditState.withFilterValues(values: Map<String, Int>): EditState = Adjustment.entries.fold(this) { state, tool ->
    val rest = auto(tool) - FilterModel.scaled(auto(tool), filterStrength)
    state.with(tool, hand(tool) + rest + FilterModel.scaled(values[tool.key] ?: 0, filterStrength))
}

/** The same edit with the sliders of [keys] (keys of [Adjustment]) at 0: what Auto measures. Other keys are ignored. */
fun EditState.withZeroed(keys: Collection<String>): EditState =
    keys.mapNotNull { Adjustment.ofKey(it) }.fold(this) { state, tool -> state.with(tool, 0) }
