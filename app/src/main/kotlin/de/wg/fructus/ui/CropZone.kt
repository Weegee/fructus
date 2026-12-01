// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.wg.fructus.R
import de.wg.fructus.core.edit.AspectRatio
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.CropRect
import de.wg.fructus.core.edit.ImageSize
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Room around the frame on the canvas, so that the handles can be grabbed at the edge of the image. */
private val CANVAS_MARGIN = 28.dp

/** Touch target of a handle. */
private val HANDLE_TOUCH = 48.dp

/** The frame never gets smaller than this on the screen while it is dragged. */
private val MIN_FRAME = 96.dp

/** Top of the number line under the ruler ticks. */
private val RULER_LABEL_TOP = 57.dp

/** Pixels per degree of the straighten ruler. */
private val RULER_DEGREE = 12.dp

/** Room on both ends of the ruler's scale for the numbers under the last ticks. */
private val RULER_OVERHANG = 24.dp

/**
 * The crop canvas: the whole upright picture turned by the angle, dimmed outside the frame, with
 * thirds and eight handles. A handle resizes the frame, a drag inside moves the image under it.
 * The view keeps still while a handle or the ruler is dragged and fits the frame again on release.
 */
@Composable
fun CropCanvas(
    controller: EditorController, shown: ImageBitmap, upright: ImageSize, modifier: Modifier = Modifier,
    shownIs: Orientation? = null,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val description = stringResource(R.string.crop_frame)
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest).clipToBounds()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val margin = with(density) { CANVAS_MARGIN.toPx() }
        val touch = with(density) { HANDLE_TOUCH.toPx() }
        val minFrame = with(density) { MIN_FRAME.toPx() }
        // A drag changes the crop with every step of the finger. Only the drawing reads it; the composition sees what
        // changes seldom (the turns, the frame shape, where the view comes to rest), so a step composes nothing.
        fun fit() = fitView(controller.live.crop.rect(upright), width, height, margin)
        val restView by remember(controller, upright, width, height, margin) {
            derivedStateOf { if (controller.cropDragging) null else fit() }
        }
        val view = remember { Animatable(Snapshot.withoutReadObservation { fit() }, CropView.Converter) }
        // The picture on screen may be older than the turns and the mirror: it is drawn turned to the current ones,
        // never stretched to the new shape, and a spin or flip covers the time until the new preview arrives.
        val current by remember(controller) {
            derivedStateOf { controller.live.crop.let { Orientation(it.quarterTurns, it.mirror) } }
        }
        val aspect by remember(controller) { derivedStateOf { controller.live.crop.aspect } }
        val spin = remember { SpinState() }
        // While the image is dragged the frame stays on the screen and the view follows the crop.
        var moving by remember { mutableStateOf(false) }
        // The hint chip shows while a handle is dragged and fades out a moment after release.
        var handleDragging by remember { mutableStateOf(false) }
        val hintAlpha = animateFloatAsState(
            if (handleDragging) 1f else 0f,
            tween(durationMillis = if (handleDragging) 120 else 400, delayMillis = if (handleDragging) 0 else 1000),
            label = "crop hint",
        )
        val hintShown by remember { derivedStateOf { hintAlpha.value > 0f } }
        // The view keeps still during a drag ([restView] is null then) and fits the frame again on release.
        LaunchedEffect(restView, current) {
            val target = restView ?: return@LaunchedEffect
            if (current != spin.settled) {
                // Turn or mirror: the frame and the picture start in the old orientation and move into the new one.
                val change = reorientation(spin.settled ?: current, current)
                spin.begin(change, spin.fit / target.scale)
                spin.settled = current
                spin.fit = target.scale
                view.snapTo(target)
                spin.progress.animateTo(1f, tween(SPIN_MS))
            } else {
                spin.fit = target.scale
                view.animateTo(target, tween(250))
            }
        }
        if (spin.settled == null) spin.settled = current
        if (spin.fit == 0f) spin.fit = view.targetValue.scale
        fun shownView(rect: CropRect): CropView =
            if (moving) view.value.copy(cx = rect.centerX.toFloat(), cy = rect.centerY.toFloat()) else view.value
        val latestUpright by rememberUpdatedState(upright)

        Canvas(
            Modifier.fillMaxSize().testTag("crop-canvas")
                .graphicsLayer {
                    val rest = 1f - spin.progress.value
                    rotationZ = spin.degrees * rest
                    scaleX = (if (spin.flip) 1f - 2f * rest else 1f) * (1f + (spin.scale - 1f) * rest)
                    scaleY = 1f + (spin.scale - 1f) * rest
                }
                .semantics { contentDescription = description }
                .pointerInput(width, height) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val sz = latestUpright
                        val startRect = controller.live.crop.rect(sz)
                        val startView = shownView(startRect)
                        val frame = frameOnScreen(startRect, startView, width, height)
                        val handle = hitHandle(frame, down.position, touch)
                        if (handle == null && !frame.contains(down.position)) return@awaitEachGesture
                        val slop = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            ?: return@awaitEachGesture
                        val minPx = (minFrame / startView.scale).toDouble()
                        if (handle == null) moving = true else handleDragging = true
                        drag(down.id) { change ->
                            change.consume()
                            val dx = (change.position.x - slop.position.x) / startView.scale.toDouble()
                            val dy = (change.position.y - slop.position.y) / startView.scale.toDouble()
                            if (handle != null) controller.resizeCrop(handle, dx, dy, sz, minPx)
                            else controller.moveCrop(dx, dy, sz)
                        }
                        handleDragging = false
                        scope.launch {
                            if (handle == null) {
                                // Hand the view over from "follows the crop" to the animation without a jump.
                                val r = controller.live.crop.rect(sz)
                                view.snapTo(CropView(startView.scale, r.centerX.toFloat(), r.centerY.toFloat()))
                                moving = false
                            }
                            controller.commitPending()
                        }
                    }
                },
        ) {
            val crop = controller.live.crop
            val rect = crop.rect(upright)
            val shownView = shownView(rect)
            val now = Orientation(crop.quarterTurns, crop.mirror)
            drawCrop(shown, upright, crop, shownView, frameOnScreen(rect, shownView, width, height), reorientation(shownIs ?: now, now))
        }
        if (hintShown) AspectHint(aspect, Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = hintAlpha.value })
    }
}

/** Duration of the spin or flip after Turn and Mirror, in milliseconds: long enough to see, shorter than a slow render. */
private const val SPIN_MS = 220

/**
 * The animation after a turn or mirror: the canvas starts [degrees] turned (and flipped when [flip], at [scale] times
 * its size) and moves into place as [progress] goes from 0 to 1. [settled] is the orientation the canvas drew last
 * and [fit] the zoom that fitted it, to start the next one from there.
 */
@Stable
private class SpinState {
    val progress = Animatable(1f)
    var degrees by mutableFloatStateOf(0f)
    var flip by mutableStateOf(false)
    var scale by mutableFloatStateOf(1f)
    var settled: Orientation? = null
    var fit = 0f

    /** Starts from what is still on screen of a spin that was cut short, plus the change [by] that came now. */
    suspend fun begin(by: Reorientation, ratio: Float) {
        val rest = 1f - progress.value
        degrees = -by.degrees + degrees * rest
        flip = by.mirror
        scale = (ratio.takeIf { it.isFinite() && it > 0f } ?: 1f) * (1f + (scale - 1f) * rest)
        progress.snapTo(0f)
    }
}

/** Says while a handle is dragged whether the shape holds the frame's proportions; a scrim keeps it readable on any photo. */
@Composable
private fun AspectHint(aspect: AspectRatio, modifier: Modifier = Modifier) {
    val text = if (aspect == AspectRatio.FREE) stringResource(R.string.crop_hint_free)
    else stringResource(R.string.crop_hint_locked, shapeName(aspect))
    Surface(
        modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp).testTag("crop-hint"),
        shape = RoundedCornerShape(16.dp),
        color = Color.Black.copy(alpha = 0.7f),
        contentColor = Color.White,
    ) {
        Text(
            text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
        )
    }
}

private fun DrawScope.drawCrop(
    shown: ImageBitmap, upright: ImageSize, crop: Crop, view: CropView, frame: androidx.compose.ui.geometry.Rect,
    reorient: Reorientation = Reorientation(0, false),
) {
    withTransform({
        translate(size.width / 2, size.height / 2)
        scale(view.scale, view.scale, Offset.Zero)
        translate(-view.cx, -view.cy)
        rotate(crop.angleDegrees.toFloat(), Offset.Zero)
        // The picture is centred on the origin, turned to the orientation of the crop and scaled to its size.
        if (reorient.mirror) scale(-1f, 1f, Offset.Zero)
        rotate(reorient.quarterTurns * 90f, Offset.Zero)
        val sideways = reorient.quarterTurns % 2 == 1
        scale(
            (if (sideways) upright.height else upright.width) / shown.width.toFloat(),
            (if (sideways) upright.width else upright.height) / shown.height.toFloat(),
            Offset.Zero,
        )
        translate(-shown.width / 2f, -shown.height / 2f)
    }) { drawImage(shown) }

    clipRect(frame.left, frame.top, frame.right, frame.bottom, ClipOp.Difference) {
        drawRect(Color.Black.copy(alpha = 0.6f))
    }

    // Lines and rectangles only: the GPU draws them directly. A stroked path the size of the frame is rasterised
    // on the CPU and uploaded again for every frame in which the frame or the turn of the canvas changes.
    val dp = density
    val shadow = Color.Black.copy(alpha = 0.35f)
    val white = Color.White
    // Thirds.
    for (pass in 0..1) {
        val color = if (pass == 0) shadow else white.copy(alpha = 0.6f)
        val width = (if (pass == 0) 2f else 1f) * dp
        for (i in 1..2) {
            val x = frame.left + frame.width * i / 3
            val y = frame.top + frame.height * i / 3
            drawLine(color, Offset(x, frame.top), Offset(x, frame.bottom), width)
            drawLine(color, Offset(frame.left, y), Offset(frame.right, y), width)
        }
    }
    // Frame line.
    drawRect(shadow, frame.topLeft, frame.size, style = Stroke(3f * dp))
    drawRect(white, frame.topLeft, frame.size, style = Stroke(1.5f * dp))
    // Handles: an L in each corner, a bar in the middle of each edge.
    val t = 4f * dp
    val arm = 22f * dp
    val bar = 12f * dp
    for (pass in 0..1) {
        val color = if (pass == 0) shadow else white
        val w = if (pass == 0) t + 2f * dp else t
        for (c in 0..3) {
            val dx = if (c % 2 == 0) 1f else -1f
            val dy = if (c < 2) 1f else -1f
            // The L sits outside the corner; its line runs half a stroke away from the frame.
            val x = (if (dx > 0) frame.left else frame.right) - dx * t / 2
            val y = (if (dy > 0) frame.top else frame.bottom) - dy * t / 2
            // The arm along the edge takes the corner square, the other one starts next to it, so the shadow is not laid twice.
            drawLine(color, Offset(x - dx * w / 2, y), Offset(x + dx * (arm + t / 2), y), w)
            drawLine(color, Offset(x, y + dy * w / 2), Offset(x, y + dy * (arm + t / 2)), w)
        }
        drawLine(color, Offset(frame.center.x - bar, frame.top), Offset(frame.center.x + bar, frame.top), w)
        drawLine(color, Offset(frame.center.x - bar, frame.bottom), Offset(frame.center.x + bar, frame.bottom), w)
        drawLine(color, Offset(frame.left, frame.center.y - bar), Offset(frame.left, frame.center.y + bar), w)
        drawLine(color, Offset(frame.right, frame.center.y - bar), Offset(frame.right, frame.center.y + bar), w)
    }
}

/** Turn, mirror and the frame shape; the sheet with the shapes opens from the last button. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CropRow(controller: EditorController, upright: ImageSize?) {
    var sheet by rememberSaveable { mutableStateOf(false) }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        LabeledIconButton(
            R.drawable.ic_rotate_left, stringResource(R.string.crop_rotate), stringResource(R.string.crop_rotate_label),
            controller::rotateLeft, upright != null, Modifier.testTag("rotate"),
        )
        LabeledIconButton(
            R.drawable.ic_flip, stringResource(R.string.crop_mirror), stringResource(R.string.crop_mirror),
            controller::mirror, upright != null, Modifier.testTag("mirror"),
        )
        Spacer(Modifier.weight(1f))
        // Derived, so that a step of a crop drag composes the row only when the shape changes.
        val shape by remember(controller, upright) {
            derivedStateOf { upright?.let { controller.live.crop.aspect to controller.live.crop.effectiveLandscape(it) } }
        }
        val label = shape?.let { (aspect, landscape) -> shapeLabel(aspect, landscape) } ?: ""
        val description = stringResource(R.string.crop_aspect_button, label)
        FilledTonalButton(
            onClick = { sheet = true },
            enabled = upright != null,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp),
            modifier = Modifier.padding(end = 8.dp).testTag("shape").semantics { contentDescription = description },
        ) {
            Icon(painterResource(R.drawable.ic_aspect), null, Modifier.size(18.dp))
            Text(label, Modifier.padding(horizontal = 8.dp))
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp))
        }
    }
    if (sheet && upright != null) {
        AspectSheet(controller.live.crop, upright, onPick = { aspect ->
            val keep = if (aspect == AspectRatio.ORIGINAL) null else controller.live.crop.landscape
            controller.setAspect(aspect, keep, upright)
        }, onOrientation = { controller.setAspect(controller.live.crop.aspect, it, upright) }, onDismiss = { sheet = false })
    }
}

/** An icon with a short label under it; the touch target is at least 48 dp, the spoken text is [description]. */
@Composable
private fun LabeledIconButton(
    icon: Int,
    description: String,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.let { if (enabled) it else it.copy(alpha = 0.38f) }
    Column(
        modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(icon), null, tint = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

/** "4:3 landscape", "Free", "Original" or "Square": the shape as the button and the list show it. */
@Composable
private fun shapeLabel(aspect: AspectRatio, landscape: Boolean): String = when (aspect) {
    AspectRatio.ORIGINAL -> stringResource(R.string.crop_shape_original)
    AspectRatio.FREE -> stringResource(R.string.crop_shape_free)
    AspectRatio.SQUARE -> stringResource(R.string.crop_shape_square)
    else -> stringResource(if (landscape) R.string.crop_shape_landscape else R.string.crop_shape_portrait, aspect.key)
}

@Composable
private fun shapeName(aspect: AspectRatio): String = when (aspect) {
    AspectRatio.ORIGINAL -> stringResource(R.string.crop_shape_original)
    AspectRatio.FREE -> stringResource(R.string.crop_shape_free)
    AspectRatio.SQUARE -> stringResource(R.string.crop_shape_square)
    else -> aspect.key
}

/** The modal sheet "Aspect ratio": orientation on top, then one row per shape. A row applies and closes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AspectSheet(
    crop: Crop,
    upright: ImageSize,
    onPick: (AspectRatio) -> Unit,
    onOrientation: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val landscape = crop.effectiveLandscape(upright)
    val orientable = crop.aspect != AspectRatio.FREE && crop.aspect != AspectRatio.SQUARE
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("aspect-sheet")) {
            Text(
                stringResource(R.string.crop_aspect_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp).semantics { heading() },
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
                listOf(false to R.string.crop_portrait, true to R.string.crop_landscape).forEachIndexed { i, (value, label) ->
                    SegmentedButton(
                        selected = landscape == value,
                        onClick = { onOrientation(value) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                        enabled = orientable,
                        // No check icon: the tint says which one is on, and the word keeps the room.
                        icon = {},
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag(if (value) "landscape" else "portrait"),
                    ) {
                        // Short words that follow the system text size; up to two lines at large text.
                        Text(stringResource(label), maxLines = 2, textAlign = TextAlign.Center)
                    }
                }
            }
            AspectRatio.entries.forEach { aspect ->
                AspectRow(aspect, crop.aspect == aspect, landscape, upright) {
                    onPick(aspect)
                    scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun AspectRow(aspect: AspectRatio, selected: Boolean, landscape: Boolean, upright: ImageSize, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.primary else colors.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = 24.dp, end = 24.dp).testTag("aspect-${aspect.key}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The outline of the shape as it would be placed now, longest side 20 dp.
        val ratio = if (aspect == AspectRatio.FREE) 18.0 / 14 else Crop.ratioOf(
            aspect, if (aspect == AspectRatio.ORIGINAL) null else landscape, upright,
        )!!
        Canvas(Modifier.size(24.dp)) {
            val long = 20.dp.toPx()
            val w = if (ratio >= 1) long else long * ratio.toFloat()
            val h = if (ratio >= 1) long / ratio.toFloat() else long
            val dash = if (aspect == AspectRatio.FREE) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
            drawRoundRect(
                tint, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h),
                androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = dash),
            )
        }
        Spacer(Modifier.width(16.dp))
        Text(
            shapeName(aspect), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            color = if (selected) colors.primary else colors.onSurface,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
        if (selected) Icon(painterResource(R.drawable.ic_check), null, tint = colors.primary)
    }
}

/** "Straighten", the angle as a big number and the tick ruler. A tap on the number sets 0. */
@Composable
fun AngleZone(controller: EditorController, upright: ImageSize?) {
    val locale = LocalConfiguration.current.locales[0]
    // What accessibility services read is the angle at rest, the committed one. During a drag it stands still, so
    // a step of the ruler changes neither the composition nor the semantics nor the layout, only what is drawn.
    val settled by remember(controller) { derivedStateOf { controller.history.present.crop.angleTenths } }
    val settledText = formatAngle(settled, locale)
    val name = stringResource(R.string.crop_straighten)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val reset = stringResource(R.string.slider_value_reset, settledText)
        TextButton(
            onClick = { if (upright != null) controller.setAngle(0, upright) },
            enabled = upright != null,
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = reset }.testTag("angle"),
        ) {
            LiveValueText(
                text = { formatAngle(controller.live.crop.angleTenths, locale) },
                settled = settledText,
                widest = remember(locale) { listOf(-444, -388, -450).map { formatAngle(it, locale) } },
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        AngleRuler(
            tenths = { controller.live.crop.angleTenths },
            settled = settled,
            name = name,
            settledText = settledText,
            enabled = upright != null,
            onSlide = { if (upright != null) controller.slideAngle(it, upright) },
            onEnd = controller::commitPending,
            onSet = { if (upright != null) controller.setAngle(it, upright) },
        )
    }
}

/**
 * One tick per degree, long every 5, the centre mark is the current angle. Dragging moves the
 * ruler under the mark, so the ticks follow the finger. For TalkBack it is a slider in 0.1° steps.
 * [tenths] is read where the ruler is drawn; [settled] is the angle at rest for accessibility services.
 */
@Composable
private fun AngleRuler(
    tenths: () -> Int,
    settled: Int,
    name: String,
    settledText: String,
    enabled: Boolean,
    onSlide: (Int) -> Unit,
    onEnd: () -> Unit,
    onSet: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    // Room for the ticks and the dot, and under them one line of numbers that grows with the text size.
    val labelLine = with(LocalDensity.current) { labelStyle.lineHeight.toDp() }
    // The numbers every 15 degrees are laid out once, not for every frame of a drag.
    val labels = remember(locale, labelStyle, measurer) {
        (-45..45 step 15).map { it to measurer.measure(formatRulerLabel(it, locale), labelStyle, softWrap = false) }
    }
    Box(
        Modifier.fillMaxWidth().height(RULER_LABEL_TOP + labelLine + 4.dp).testTag("ruler").clipToBounds()
            .semantics {
                contentDescription = name
                stateDescription = settledText
                progressBarRangeInfo = ProgressBarRangeInfo(settled / 10f, -45f..45f, steps = 2 * Crop.MAX_ANGLE_TENTHS - 1)
                setProgress { value ->
                    onSet((value * 10).roundToInt().coerceIn(-Crop.MAX_ANGLE_TENTHS, Crop.MAX_ANGLE_TENTHS))
                    true
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val perTenth = RULER_DEGREE.toPx() / 10
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = tenths()
                    val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                        ?: return@awaitEachGesture
                    var last = start
                    horizontalDrag(down.id) { change ->
                        change.consume()
                        val t = (start - (change.position.x - slop.position.x) / perTenth).roundToInt()
                            .coerceIn(-Crop.MAX_ANGLE_TENTHS, Crop.MAX_ANGLE_TENTHS)
                        if (t != last) {
                            if ((last < 0 && t >= 0) || (last > 0 && t <= 0)) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            last = t
                            onSlide(t)
                        }
                    }
                    onEnd()
                }
            },
    ) {
        // The scale from -45 to 45 degrees is drawn once into a layer of its own, wider than the screen and centred
        // on level; a drag only shifts that layer under the mark, so a step neither records nor draws the ticks again.
        Canvas(
            Modifier.requiredWidth(RULER_DEGREE * 90 + RULER_OVERHANG * 2).fillMaxHeight().graphicsLayer {
                translationX = -tenths() / 10f * RULER_DEGREE.toPx()
                compositingStrategy = CompositingStrategy.Offscreen
            },
        ) {
            val perDegree = RULER_DEGREE.toPx()
            val cx = size.width / 2
            val tick = colors.onSurfaceVariant
            for (k in -45..45) {
                val x = cx + k * perDegree
                val long = k % 5 == 0
                val top = (if (long) 12 else 20).dp.toPx()
                val bottom = (if (long) 44 else 36).dp.toPx()
                drawLine(
                    tick.copy(alpha = if (long) 0.9f else 0.7f), Offset(x, top), Offset(x, bottom),
                    strokeWidth = (if (long) 2f else 1.5f).dp.toPx(),
                )
            }
            // The numbers every 15 degrees, centred under their tick.
            for ((k, text) in labels) drawText(text, topLeft = Offset(cx + k * perDegree - text.size.width / 2, RULER_LABEL_TOP.toPx()))
            // A dot below the zero tick shows where level is.
            drawCircle(tick, 3.dp.toPx(), Offset(cx, 50.dp.toPx()))
        }
        // The mark in the middle is the current angle.
        Canvas(Modifier.matchParentSize()) {
            val cx = size.width / 2
            drawLine(colors.primary, Offset(cx, 6.dp.toPx()), Offset(cx, 50.dp.toPx()), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
