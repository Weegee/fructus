// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import de.wg.fructus.R
import de.wg.fructus.io.Tour
import de.wg.fructus.io.TourState
import kotlin.math.roundToInt

/**
 * The steps of the introduction tour, in the order of the tour and in one place (house HIG). Each shows one
 * thing where it is. A new control or view brings its step here; an [id] is never reused.
 */
enum class TourStep(val id: String, @StringRes val title: Int, @StringRes val body: Int) {
    AUTO("auto", R.string.tour_auto_title, R.string.tour_auto_body),
    COMPARE("compare", R.string.editor_compare, R.string.tour_compare_body),
    AREAS("areas", R.string.tour_areas_title, R.string.tour_areas_body),
    DONE("done", R.string.editor_done, R.string.tour_done_body),

    /**
     * Last: the way back to the tour. The id changed with what the page holds: "settings" until 0.5 (Auto style),
     * "export-settings" until the debug log came.
     */
    SETTINGS("settings-debug-log", R.string.settings_title, R.string.tour_settings_body),
}

/** The running tour: which step shows, and where its element is. */
class TourController(prefs: SharedPreferences) {
    private val state = TourState(prefs, TourStep.entries.map { it.id })
    private var running by mutableStateOf<Tour?>(null)
    private var index by mutableIntStateOf(0)

    val step: TourStep? get() = running?.let { tour -> TourStep.entries.first { it.id == tour.ids[index] } }
    val position: Int get() = index + 1
    val count: Int get() = running?.ids?.size ?: 0
    val isNew: Boolean get() = running?.isNew == true

    /** Bounds of the elements on screen, in root coordinates. */
    val bounds = mutableStateMapOf<TourStep, Rect>()

    fun startAutomatic() {
        if (running == null) state.automatic()?.let(::show)
    }

    fun replay() = show(state.replay())

    private fun show(tour: Tour) {
        index = tour.start
        running = tour
    }

    fun next() {
        state.mark(step?.id ?: return)
        if (position < count) index++ else end()
    }

    /** One step back; in the first step Back ends the tour, not the app. */
    fun back() {
        if (index > 0) index-- else leave()
    }

    /** Ended before the step that names the way back: the person is told it elsewhere. */
    var onLeftEarly: () -> Unit = {}

    fun leave() {
        val early = !isNew && position < count
        end()
        if (early) onLeftEarly()
    }

    private fun end() {
        state.finish()
        running = null
    }

    /** Whoever uses the element shown goes on as with Next. */
    fun used(element: TourStep) {
        if (step == element) next()
    }
}

val LocalTour = staticCompositionLocalOf<TourController?> { null }

/**
 * A control or group of the screen under the tour. While a step points elsewhere, keys cannot enter it and
 * TalkBack does not see it; touches are stopped by the shade. [element] is what the step must be to leave it open.
 */
@Composable
fun Modifier.tourLock(element: TourStep? = null): Modifier {
    val tour = LocalTour.current ?: return this
    fun locked() = tour.step.let { it != null && it != element }
    return then(if (locked()) Modifier.clearAndSetSemantics {} else Modifier)
        // The chain stays the same whether it is locked or not, so that nothing below is rebuilt.
        .focusProperties { onEnter = { if (locked()) cancelFocusChange() } }
        .focusGroup()
}

/** Marks the element a step points at; the other steps lock it. Without a tour around it, it does nothing. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tourTarget(element: TourStep): Modifier {
    val tour = LocalTour.current ?: return this
    val requester = remember { BringIntoViewRequester() }
    val showing = tour.step == element
    LaunchedEffect(showing) { if (showing) requester.bringIntoView() }
    DisposableEffect(tour, element) { onDispose { tour.bounds.remove(element) } }
    return this
        .bringIntoViewRequester(requester)
        .onGloballyPositioned { tour.bounds[element] = it.boundsInRoot() }
        .tourLock(element)
}

/** Draws the running tour over [content]. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TourHost(tour: TourController, onLeftEarly: () -> Unit = {}, content: @Composable () -> Unit) {
    SideEffect { tour.onLeftEarly = onLeftEarly }
    var origin by remember { mutableStateOf(Offset.Zero) }
    CompositionLocalProvider(LocalTour provides tour) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
            val screen = remember { FocusRequester() }
            Box(Modifier.focusRequester(screen).focusGroup()) { content() }
            val step = tour.step
            // What had the focus gets it back after the tour. This effect runs before the card asks for it.
            val running = step != null
            var wasRunning by remember { mutableStateOf(false) }
            LaunchedEffect(running) {
                if (running) screen.saveFocusedChild()
                else if (wasRunning && !screen.restoreFocusedChild()) screen.requestFocus()
                wasRunning = running
            }
            if (step != null) {
                BackHandler(onBack = tour::back)
                // A little air around the element, so that the frame does not crowd it.
                val air = with(LocalDensity.current) { HOLE_AIR.toPx() }
                val hole = tour.bounds[step]?.takeUnless { it.isEmpty }?.translate(-origin.x, -origin.y)?.inflate(air)?.roundToIntRect()
                Shade(hole)
                PlacedCard(hole) { TourCard(tour, step) }
            }
        }
    }
}

private val HOLE_AIR = 4.dp
private val HOLE_CORNER = 12.dp
private val RING = 3.dp

/** Dims all but [hole] and takes the touches there; the hole lets them through to the element. */
@Composable
private fun Shade(hole: IntRect?) {
    val ring = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize().testTag("tour-shade")) {
        val frame = hole?.let {
            RoundRect(Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()), CornerRadius(HOLE_CORNER.toPx()))
        }
        val path = Path().apply { if (frame != null) addRoundRect(frame) }
        clipPath(path, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.6f)) }
        if (frame != null) drawPath(path, ring, style = Stroke(RING.toPx()))
    }
    BoxAround(hole)
}

/** Four touch blockers around the hole, or one over everything. */
@Composable
private fun BoxAround(hole: IntRect?) {
    var window by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { window = it.size }) {
        val (width, height) = window
        if (hole == null) {
            Blocker(IntRect(0, 0, width, height))
        } else {
            Blocker(IntRect(0, 0, width, hole.top))
            Blocker(IntRect(0, hole.bottom, width, height))
            Blocker(IntRect(0, hole.top, hole.left, hole.bottom))
            Blocker(IntRect(hole.right, hole.top, width, hole.bottom))
        }
    }
}

@Composable
private fun Blocker(area: IntRect) {
    if (area.width <= 0 || area.height <= 0) return
    val size = with(LocalDensity.current) { Modifier.size(area.width.toDp(), area.height.toDp()) }
    Box(
        Modifier.offset { area.topLeft }.then(size).pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        },
    )
}

private fun fitsBeside(area: IntRect, hole: IntRect, width: Int, gap: Int) =
    hole.left - area.left - gap >= width || area.right - hole.right - gap >= width

/** How high the card may be: the window's height beside the element, else the larger space above or below it. */
internal fun cardRoom(area: IntRect, hole: IntRect?, width: Int, gap: Int): Int =
    if (hole == null || fitsBeside(area, hole, width, gap)) area.height
    else maxOf(0, area.bottom - hole.bottom - gap, hole.top - area.top - gap)

/**
 * Where a card of this size goes, never over the element: below it, else above it, else beside it (landscape).
 * [height] is at most [cardRoom]. [area] is the window without the system bars.
 */
internal fun placeCard(area: IntRect, hole: IntRect?, width: Int, height: Int, gap: Int): IntOffset {
    fun x(wanted: Int) = wanted.coerceIn(area.left, maxOf(area.left, area.right - width))
    fun y(wanted: Int) = wanted.coerceIn(area.top, maxOf(area.top, area.bottom - height))
    if (hole == null) return IntOffset(x(area.center.x - width / 2), y(area.bottom - height))
    val centred = x(hole.center.x - width / 2)
    val level = y(hole.center.y - height / 2)
    return when {
        height <= area.bottom - hole.bottom - gap -> IntOffset(centred, hole.bottom + gap)
        height <= hole.top - area.top - gap -> IntOffset(centred, hole.top - gap - height)
        hole.left - area.left - gap >= width -> IntOffset(hole.left - gap - width, level)
        else -> IntOffset(x(hole.right + gap), level)
    }
}

/** Measures the card first and places it by its real size. */
@Composable
private fun PlacedCard(hole: IntRect?, card: @Composable () -> Unit) {
    val insets = WindowInsets.safeDrawing
    val direction = LocalLayoutDirection.current
    Layout(card) { measurables, constraints ->
        val gap = 8.dp.toPx().roundToInt()
        val area = IntRect(
            insets.getLeft(this, direction) + gap,
            insets.getTop(this) + gap,
            constraints.maxWidth - insets.getRight(this, direction) - gap,
            constraints.maxHeight - insets.getBottom(this) - gap,
        )
        // In landscape a wider card keeps the buttons in one row; in portrait the window limits it.
        val landscape = constraints.maxWidth > constraints.maxHeight
        val width = minOf((if (landscape) 380 else 320).dp.roundToPx(), area.width)
        val room = cardRoom(area, hole, width, gap)
        val placed = measurables.first().measure(Constraints(minWidth = width, maxWidth = width, maxHeight = room))
        layout(constraints.maxWidth, constraints.maxHeight) { placed.place(placeCard(area, hole, width, placed.height, gap)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TourCard(tour: TourController, step: TourStep) {
    val name = stringResource(step.title)
    val title = if (tour.isNew) stringResource(R.string.tour_new_title, name) else name
    val position = stringResource(R.string.tour_position, tour.position, tour.count)
    val pane = "$position: $title"
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = Modifier.testTag("tour-card").semantics { paneTitle = pane },
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
            // Where the room is short, the text scrolls and the buttons stay in view.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (tour.count > 1) {
                    Text(position, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(stringResource(step.body), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
            // With a keyboard every step starts on Next; in touch mode the request does nothing.
            val next = remember { FocusRequester() }
            LaunchedEffect(step) { next.requestFocus() }
            val last = tour.position == tour.count
            val button = Modifier.heightIn(min = 48.dp)
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (!last) TextButton(onClick = tour::leave, modifier = button.testTag("tour-end")) { Text(stringResource(R.string.tour_end)) }
                if (tour.position > 1) {
                    TextButton(onClick = tour::back, modifier = button.testTag("tour-back")) { Text(stringResource(R.string.tour_back)) }
                }
                Button(onClick = tour::next, modifier = button.focusRequester(next).testTag("tour-next")) {
                    val label = when {
                        !last -> R.string.tour_next
                        tour.isNew -> R.string.tour_got_it
                        else -> R.string.tour_done
                    }
                    Text(stringResource(label))
                }
            }
        }
    }
}
