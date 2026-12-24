// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import de.wg.fructus.R
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.ImageSize
import de.wg.fructus.replacesAuto
import de.wg.fructus.shown

/**
 * The editor, variant A of M0 (t2j-2y9): close and Done on top, the image, a row with undo, redo,
 * compare and reset, the tool row of the active area with one slider, the navigation bar.
 * In landscape (wider than high and less than [LANDSCAPE_MAX_HEIGHT] high) the image sits left and
 * the same controls in the same order fill a panel on the right (variant A of vky-m86).
 */
@Composable
fun EditorScreen(
    controller: EditorController,
    original: ImageBitmap?,
    preview: ImageBitmap?,
    onClose: () -> Unit,
    onDone: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    filterThumbnails: Map<String?, android.graphics.Bitmap> = emptyMap(),
    previewOrientation: Orientation? = null,
    previewSurface: PreviewSurfaceHost? = null,
    onAuto: () -> Unit = {},
    autoOutcome: AutoOutcome? = null,
    onAutoOutcomeShown: () -> Unit = {},
    onSettings: () -> Unit = {},
) {
    // The tour goes on when its element is used, by touch, key or TalkBack alike: the actions say so.
    val tour = LocalTour.current
    val autoTap = { tour?.used(TourStep.AUTO); onAuto() }
    // The first step shows Auto, which only the Adjust area has.
    val tourStep = tour?.step
    LaunchedEffect(tourStep) { if (tourStep == TourStep.AUTO) controller.selectArea(Area.ADJUST) }
    // TalkBack switches Compare on; the next step locks the button, so leaving a step switches it off.
    if (tourStep != null) DisposableEffect(tourStep) { onDispose { controller.comparing = false } }
    FramePerfLog()
    AutoMessage(controller, snackbar, autoOutcome, onAutoOutcomeShown)
    HighFrameRate()
    val shown = if (controller.comparing) original else preview ?: original
    // The crop area needs the whole picture in the orientation it was made for; the original stands in until
    // the first preview or while the preview shows a crop.
    val useOriginal = preview == null || previewOrientation?.cropped == true
    val cropShown = if (useOriginal) original else preview
    val cropShownIs = if (useOriginal) UPRIGHT_ORIGINAL else previewOrientation
    // The crop area works on the whole upright image; its size follows from the source and the turns.
    // Derived, so that a slider tick (which changes live) does not recompose the whole editor: only a turn does.
    val upright by remember(original) { derivedStateOf { original?.let { controller.live.crop.upright(ImageSize(it.width, it.height)) } } }
    val changed by remember(controller) { derivedStateOf { controller.hasChanges } }
    val selectArea = { area: Area -> tour?.used(TourStep.AREAS); controller.selectArea(area) }
    // The tags double as resource ids, so that the frame-time gate (framegate/) finds the controls from outside the app.
    BoxWithConstraints(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        if (maxWidth > maxHeight && maxHeight < LANDSCAPE_MAX_HEIGHT) {
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
            ) { padding ->
                Row(Modifier.fillMaxSize().padding(padding)) {
                    MessageOverImage(snackbar, Modifier.weight(1f).fillMaxHeight().tourLock()) {
                        ImageArea(controller, original, shown, upright, Modifier.fillMaxSize(), cropShown, cropShownIs, previewSurface)
                    }
                    // The slider and the area bar stay put; at large text only the part above scrolls (in the crop area the ruler scrolls too).
                    Column(Modifier.width(PANEL_WIDTH).fillMaxHeight()) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            EditorTopBar(changed, onClose, onSettings, onDone, insets = false)
                            ToolChoice(controller, upright, filterThumbnails, autoTap)
                            // The crop area has more to reach than the tool areas, so its ruler scrolls with it.
                            if (controller.area == Area.CROP) ToolValue(controller, upright)
                        }
                        if (controller.area != Area.CROP) ToolValue(controller, upright)
                        Box(Modifier.tourTarget(TourStep.AREAS)) { AreaBar(controller.area, selectArea, insets = false) }
                    }
                }
            }
        } else {
            Scaffold(
                topBar = { EditorTopBar(changed, onClose, onSettings, onDone) },
                bottomBar = { Box(Modifier.tourTarget(TourStep.AREAS)) { AreaBar(controller.area, selectArea) } },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    MessageOverImage(snackbar, Modifier.weight(1f).fillMaxWidth().tourLock()) {
                        ImageArea(controller, original, shown, upright, Modifier.fillMaxSize(), cropShown, cropShownIs, previewSurface)
                    }
                    ToolZone(controller, upright, filterThumbnails, autoTap)
                }
            }
        }
    }
}

/** Landscape layout only below this height; taller windows (tablets) keep the portrait order. */
private val LANDSCAPE_MAX_HEIGHT = 600.dp

/** Width of the control panel in landscape: room for the action row and five tools. */
private val PANEL_WIDTH = 400.dp

/** Messages sit at the foot of the image, so that they never cover the slider or the tools. */
@Composable
private fun MessageOverImage(snackbar: SnackbarHostState, modifier: Modifier, image: @Composable () -> Unit) {
    Box(modifier) {
        image()
        // Beside a long action large text would be left with a column of single words.
        val largeText = LocalDensity.current.fontScale > 1.3f
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)) {
            Snackbar(it, actionOnNewLine = largeText && it.visuals.actionLabel != null)
        }
    }
}

/** The image: in the crop area the frame canvas, elsewhere the result with zoom. */
@Composable
private fun ImageArea(
    controller: EditorController, original: ImageBitmap?, shown: ImageBitmap?, upright: ImageSize?, modifier: Modifier,
    cropShown: ImageBitmap?, cropShownIs: Orientation?, previewSurface: PreviewSurfaceHost?,
) {
    if (controller.area == Area.CROP && !controller.comparing && cropShown != null && upright != null) {
        CropCanvas(controller, cropShown, upright, modifier, cropShownIs)
    } else {
        ImageCanvas(original, shown, controller.comparing, modifier, previewSurface)
    }
}

/** Action row and the controls of the active area. */
@Composable
private fun ToolZone(controller: EditorController, upright: ImageSize?, filterThumbnails: Map<String?, android.graphics.Bitmap>, onAuto: () -> Unit) {
    ToolChoice(controller, upright, filterThumbnails, onAuto)
    ToolValue(controller, upright)
}

/** Action row and the tool row of the active area. */
@Composable
private fun ToolChoice(controller: EditorController, upright: ImageSize?, filterThumbnails: Map<String?, android.graphics.Bitmap>, onAuto: () -> Unit) {
    ActionRow(controller)
    when (controller.area) {
        Area.ADJUST -> ToolRow(controller, onAuto)
        Area.CROP -> Box(Modifier.tourLock()) { CropRow(controller, upright) }
        Area.FILTER -> Box(Modifier.tourLock()) { FilterRow(controller, filterThumbnails) }
        else -> Text(stringResource(R.string.area_later), style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp))
    }
}

/** The slider of the selected tool. */
@Composable
private fun ToolValue(controller: EditorController, upright: ImageSize?) {
    Box(Modifier.tourLock()) { ToolControl(controller, upright) }
}

@Composable
private fun ToolControl(controller: EditorController, upright: ImageSize?) {
    if (controller.area == Area.CROP) return AngleZone(controller, upright)
    if (controller.area == Area.FILTER) return FilterStrengthZone(controller)
    if (controller.area != Area.ADJUST) return
    SliderZone(controller, controller.selected)
}

@Composable
private fun EditorTopBar(changed: Boolean, onClose: () -> Unit, onSettings: () -> Unit, onDone: () -> Unit, insets: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().then(if (insets) Modifier.statusBarsPadding() else Modifier)
            .heightIn(min = 64.dp).padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose, modifier = Modifier.tourLock()) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.editor_close))
        }
        Spacer(Modifier.weight(1f))
        val tour = LocalTour.current
        IconButton(onClick = { tour?.used(TourStep.SETTINGS); onSettings() }, modifier = Modifier.padding(end = 8.dp).tourTarget(TourStep.SETTINGS).testTag("settings")) {
            Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings_title))
        }
        val label = @Composable { Text(stringResource(R.string.editor_done)) }
        val done = Modifier.tourTarget(TourStep.DONE).testTag("done")
        val finish = { tour?.used(TourStep.DONE); onDone() }
        if (changed) Button(onClick = finish, modifier = done, content = { label() })
        else OutlinedButton(onClick = finish, modifier = done, content = { label() })
    }
}

/** Zoom and offset of the image, for tests of T-CMP-1. */
internal val ImageZoom = SemanticsPropertyKey<String>("ImageZoom")
private var SemanticsPropertyReceiver.imageZoom by ImageZoom

/**
 * The image on a neutral surface. Two fingers zoom and move, a double tap toggles 2.5 times. The
 * zoom lives here, so the original shown during Compare sits in the same place (T-CMP-1).
 */
@Composable
private fun ImageCanvas(original: ImageBitmap?, shown: ImageBitmap?, comparing: Boolean, modifier: Modifier, surface: PreviewSurfaceHost? = null) {
    var scale by remember(original) { mutableFloatStateOf(1f) }
    var offset by remember(original) { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 8f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .pointerInput(original) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale > 1f) 1f else 2.5f
                    offset = Offset.Zero
                })
            }
            .transformable(transform),
        contentAlignment = Alignment.Center,
    ) {
        val frameSize = if (surface?.wanted == true) surface.frameSize else null
        val onSurface = frameSize != null && !comparing
        if (shown == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text(stringResource(R.string.editor_loading), Modifier.padding(top = 16.dp))
            }
        } else {
            Image(
                bitmap = shown,
                contentDescription = stringResource(if (comparing) R.string.editor_original else R.string.editor_image),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().testTag("image").semantics { imageZoom = "$scale@$offset" }.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                    // Under the surface that shows the live picture the bitmap is the stale one: hide it, keep its semantics.
                    alpha = if (onSurface) 0f else 1f
                },
            )
            if (surface != null && surface.wanted) {
                // Zero-copy preview: the renderer draws straight to this surface; zoom and pan move it like the bitmap.
                PreviewSurface(
                    surface, frameSize ?: IntSize(shown.width, shown.height), visible = onSurface && !comparing,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                )
            }
            if (comparing) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                ) {
                    Text(stringResource(R.string.editor_original), Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionRow(controller: EditorController) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val canUndo by remember(controller) { derivedStateOf { controller.history.canUndo || controller.live != controller.history.present } }
        val canReset by remember(controller) { derivedStateOf { controller.canReset } }
        IconButton(onClick = controller::undo, enabled = canUndo, modifier = Modifier.tourLock()) {
            Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.editor_undo))
        }
        IconButton(onClick = controller::redo, enabled = controller.history.canRedo, modifier = Modifier.tourLock()) {
            Icon(painterResource(R.drawable.ic_redo), stringResource(R.string.editor_redo))
        }
        Spacer(Modifier.weight(1f))
        CompareButton(controller)
        TextButton(onClick = controller::reset, enabled = canReset, modifier = Modifier.tourLock()) {
            Text(stringResource(if (controller.area == Area.CROP) R.string.crop_reset else R.string.editor_reset))
        }
    }
}

/**
 * Shows the original while held. Accessibility services cannot hold, so their click switches
 * Compare on and off instead (T-UI-6); Space and Enter on the focused button do the same.
 */
@Composable
private fun CompareButton(controller: EditorController) {
    val tour = LocalTour.current
    val label = stringResource(R.string.editor_compare)
    val stateText = stringResource(if (controller.comparing) R.string.auto_on else R.string.auto_off)
    fun toggle() {
        controller.comparing = !controller.comparing
        // Only once the original is off again: the next step locks Compare.
        if (!controller.comparing) tour?.used(TourStep.COMPARE)
    }
    val interaction = remember { MutableInteractionSource() }
    // As with any button, a key counts when it is released and was pressed here.
    var keyDown by remember { mutableStateOf(false) }
    Box(
        Modifier.tourTarget(TourStep.COMPARE).heightIn(min = 48.dp).widthIn(min = 48.dp)
            .clip(CircleShape)
            .indication(interaction, LocalIndication.current)
            .onFocusChanged { if (!it.isFocused) keyDown = false }
            .onKeyEvent { event ->
                if (event.key !in PRESS_KEYS) return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    keyDown = true
                } else if (event.type == KeyEventType.KeyUp && keyDown) {
                    keyDown = false
                    toggle()
                }
                true
            }
            .focusable(interactionSource = interaction)
            .pointerInput(tour) {
                detectTapGestures(onPress = {
                    controller.comparing = true
                    try {
                        if (tryAwaitRelease()) tour?.used(TourStep.COMPARE)
                    } finally {
                        controller.comparing = false
                    }
                })
            }
            .semantics {
                role = Role.Button
                contentDescription = label
                stateDescription = stateText
                onClick {
                    toggle()
                    true
                }
            }
            .testTag("compare")
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
}

/** The keys that press a button. */
private val PRESS_KEYS = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

@Composable
private fun ToolRow(controller: EditorController, onAuto: () -> Unit) {
    val tools = Adjustment.entries
    val scroll = rememberLazyListState()
    // Auto leads the row; the tour brings it back into view.
    val tourShowsAuto = LocalTour.current?.step == TourStep.AUTO
    LaunchedEffect(tourShowsAuto) { if (tourShowsAuto) scroll.scrollToItem(0) }
    LazyRow(
        state = scroll,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    ) {
        // Actions lead the row (variant B of fkernd); a further action gets its own item here.
        item(key = "auto") { AutoButton(controller, onAuto, Modifier.padding(end = 4.dp).tourTarget(TourStep.AUTO)) }
        itemsIndexed(tools) { _, tool ->
            Box(Modifier.tourLock()) { ToolButton(tool, controller) }
        }
    }
}

/**
 * Auto: an action, not a tool. Filled, without a value, never selected; a tap sets the sliders at once. While a filter
 * does its work ([replacesAuto]) it is pale and names that filter, which also explains sliders that went to 0.
 */
@Composable
private fun AutoButton(controller: EditorController, onAuto: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val replacedBy by remember(controller) { derivedStateOf { controller.live.let { if (it.replacesAuto) it.filter else null } } }
    val filter = replacedBy?.let { stringResource(filterNameRes(it)) }
    val description = if (filter == null) stringResource(R.string.adjust_auto_description)
        else stringResource(R.string.adjust_auto_blocked, filter)
    Column(
        modifier.widthIn(min = 64.dp).clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onAuto)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .testTag("auto")
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape)
            .background(if (filter == null) colors.secondaryContainer else colors.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_auto), null, tint = if (filter == null) colors.onSecondaryContainer else colors.onSurfaceVariant)
        }
        Text(stringResource(R.string.adjust_auto), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium,
            color = colors.onSurface, modifier = Modifier.padding(top = 4.dp))
        // Room for the value the tools beside it show, so that all names share a line.
        Text(filter.orEmpty(), style = MaterialTheme.typography.labelMedium, color = colors.primary)
    }
}

/** After Auto: how many sliders it set, with Undo; or why there was nothing to change, and the way out of it. */
@Composable
private fun AutoMessage(controller: EditorController, snackbar: SnackbarHostState, outcome: AutoOutcome?, onShown: () -> Unit) {
    val count = outcome?.set ?: 0
    val blocked = outcome?.blockedBy
    val text = when {
        blocked != null -> stringResource(R.string.adjust_auto_blocked, stringResource(filterNameRes(blocked)))
        outcome?.changed == true -> pluralStringResource(R.plurals.adjust_auto_done, count, count)
        else -> stringResource(R.string.adjust_auto_nothing)
    }
    val action = when {
        blocked != null -> stringResource(R.string.filter_remove)
        outcome?.changed == true -> stringResource(R.string.editor_undo)
        else -> null
    }
    val context = LocalContext.current
    // Showing runs in its own scope: clearing the outcome restarts this effect, which would otherwise cancel the snackbar.
    val scope = rememberCoroutineScope()
    LaunchedEffect(outcome) {
        if (outcome == null) return@LaunchedEffect
        onShown()
        snackbar.currentSnackbarData?.dismiss()
        scope.launch {
            if (action == null) {
                snackbar.showSnackbar(text)
                return@launch
            }
            // With TalkBack the offer stays until it is closed, like the message after replacing the original.
            val reader = (context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)
                ?.isTouchExplorationEnabled == true
            val result = snackbar.showSnackbar(text, actionLabel = action, withDismissAction = reader,
                duration = if (reader) SnackbarDuration.Indefinite else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) {
                if (outcome.blockedBy != null) controller.selectFilter(null) else controller.undo()
            }
        }
    }
}

@Composable
private fun ToolButton(tool: Adjustment, controller: EditorController) {
    val on = controller.selected == tool
    // Derived, so that a slider tick recomposes only the button whose value changed.
    val value by remember(tool, controller) { derivedStateOf { controller.live.shown(tool) } }
    val name = stringResource(tool.label())
    val valueText = formatValue(value)
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(min = 64.dp).clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Tab) { controller.select(tool) }
            .semantics(mergeDescendants = true) {
                selected = on
                stateDescription = valueText
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val changed = value != 0
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(if (on) colors.primaryContainer else colors.surfaceContainerHigh)
                .then(if (changed) Modifier.border(BorderStroke(2.dp, colors.primary), CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(tool.icon()), null, tint = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
        Text(name, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = colors.onSurface,
            modifier = Modifier.padding(top = 4.dp))
        Text(if (changed) valueText else "", style = MaterialTheme.typography.labelMedium, color = colors.primary)
    }
}

@Composable
private fun SliderZone(controller: EditorController, tool: Adjustment) {
    val value = controller.live.shown(tool)
    val name = stringResource(tool.label())
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
            val reset = stringResource(R.string.slider_value_reset, formatValue(value))
            TextButton(
                onClick = { controller.zero(tool) },
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = reset }.testTag("value"),
            ) {
                Text(formatValue(value), style = MaterialTheme.typography.titleMedium)
            }
        }
        AdjustSlider(
            tool = tool,
            value = value,
            name = name,
            onSlide = { controller.slide(tool, it) },
            onSlideEnd = controller::commitPending,
            onStep = { controller.step(tool, it) },
        )
    }
}

@Composable
private fun AreaBar(area: Area, onSelect: (Area) -> Unit, insets: Boolean = true) {
    NavigationBar(windowInsets = if (insets) NavigationBarDefaults.windowInsets else WindowInsets(0)) {
        listOf(
            Triple(Area.ADJUST, R.drawable.ic_tune, R.string.area_adjust),
            Triple(Area.FILTER, R.drawable.ic_filter, R.string.area_filter),
            Triple(Area.CROP, R.drawable.ic_crop, R.string.area_crop),
        ).forEach { (a, icon, label) ->
            NavigationBarItem(
                selected = area == a,
                onClick = { onSelect(a) },
                modifier = Modifier.testTag("area-" + a.name.lowercase()),
                icon = { Icon(painterResource(icon), null) },
                label = {
                    // One line: at large text sizes the label shrinks (8 sp at 200 % still draws as 16) instead of breaking a word (T-UI-2).
                    val size = LocalTextStyle.current.fontSize
                    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(stringResource(label), maxLines = 1, textAlign = TextAlign.Center,
                            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = size),
                            modifier = Modifier.widthIn(max = maxWidth))
                    }
                },
            )
        }
    }
}
