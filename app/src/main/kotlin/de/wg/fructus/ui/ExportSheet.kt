// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ModalBottomSheetProperties
import de.wg.fructus.R
import de.wg.fructus.core.codec.EncodeSpec
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.codec.SizeNote
import de.wg.fructus.io.FailureKind
import de.wg.fructus.core.io.Blocked
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.io.ExportOptions
import kotlin.math.roundToInt

/** Whether and how "Replace original" works for the open image. */
sealed interface ReplaceState {
    data object Checking : ReplaceState
    data object Direct : ReplaceState
    data object AfterPrompt : ReplaceState

    /** Android hid the location: tapping the row explains and asks for the location access once. */
    data object AskLocation : ReplaceState

    /** [reason] null: the draft does not know its source (written before M6). */
    data class Unavailable(val reason: Blocked?) : ReplaceState
}

/** What the export sheet shows. */
data class ExportSheetState(
    /** Format of the source; the export format follows it (HEIF becomes JPEG). */
    val format: ImageFormat?,
    val options: ExportOptions,
    /** Size of the finished export, formatted; null while it is being made. */
    val sizeText: String?,
    val failed: Boolean,
    val replace: ReplaceState,
    /** Screenshot: "Copy and delete screenshot" leads. */
    val copyAndDelete: Boolean,
    /** An action is running; the buttons wait. */
    val busy: Boolean,
    /** Where "Save as copy" puts the file. */
    val folder: CopyFolder = CopyFolder.DEFAULT,
    /** False: the picked [folder] is gone or its access revoked. */
    val folderAvailable: Boolean = true,
    val originalSizeText: String? = null,
    /** The source has a gainmap that the export can keep. */
    val canKeepHdr: Boolean = false,
    /** The source's EXIF holds a location. */
    val hasLocation: Boolean = false,
    /** Android hides the location of the source, and the settings say to remove it: the switch is there too. */
    val removesHidden: Boolean = false,
    /** Sizes of the presets "Optimal" and "Smaller" where they are not picked, once known ("Format and size"). */
    val optimalSizeText: String? = null,
    val smallerSizeText: String? = null,
    /** Why the export failed, when it did; picks the line the sheet shows. */
    val failure: FailureKind? = null,
    /** What the rule "Optimal is never larger than the original" did to the finished file. */
    val note: SizeNote = SizeNote.NONE,
    /** The dialog that explains why Fructus asks for the location access is open. */
    val locationDialog: Boolean = false,
)

/** Actions of the export sheet. */
class ExportActions(
    val onDismiss: () -> Unit = {},
    val onSaveCopy: () -> Unit = {},
    val onReplace: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onCopy: () -> Unit = {},
    val onCopyAndDelete: () -> Unit = {},
    val onOptions: (ExportOptions) -> Unit = {},
    val onFormatPage: () -> Unit = {},
    /** "Continue" in the location dialog: Android's own question follows. */
    val onLocationContinue: () -> Unit = {},
    /** "Not now" in the location dialog. */
    val onLocationDecline: () -> Unit = {},
)

/** The export sheet (variant A, qhw-nf6) with its second page "Format and size" (variant A, na9-evj). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(state: ExportSheetState, actions: ExportActions) {
    var formatPage by rememberSaveable { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        sheetState = sheetState,
        // A lighter surface than the default keeps the sheet's edge visible in dark mode.
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        // Back closes the second page first, then the sheet.
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !formatPage),
    ) {
        BackHandler(enabled = formatPage) { formatPage = false }
        val scroll = rememberScrollState()
        val fade = MaterialTheme.colorScheme.surfaceContainerHigh
        Column(
            Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    // Shows that more follows below, for example with text at 200 %.
                    if (scroll.canScrollForward) {
                        val h = 48.dp.toPx()
                        drawRect(Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade), startY = size.height - h, endY = size.height),
                            topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
                    }
                }
                .verticalScroll(scroll)
                .padding(bottom = 24.dp),
        ) {
            if (formatPage) FormatPage(state, actions.onOptions, onBack = { formatPage = false })
            else MainPage(state, actions, onFormat = { formatPage = true; actions.onFormatPage() })
        }
    }
    if (state.locationDialog) LocationDialog(actions)
}

/** Why Fructus asks for the location access, before Android asks (fq28jk, variant P1). */
@Composable
private fun LocationDialog(actions: ExportActions) {
    AlertDialog(
        onDismissRequest = actions.onLocationDecline,
        title = { Text(stringResource(R.string.location_title)) },
        text = { Text(stringResource(R.string.location_body)) },
        confirmButton = { TextButton(onClick = actions.onLocationContinue) { Text(stringResource(R.string.location_continue)) } },
        dismissButton = { TextButton(onClick = actions.onLocationDecline) { Text(stringResource(R.string.location_not_now)) } },
    )
}

@Composable
private fun MainPage(state: ExportSheetState, actions: ExportActions, onFormat: () -> Unit) {
    val title = stringResource(R.string.export_title)
    Column(Modifier.semantics { paneTitle = title }) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp).semantics { heading() },
        )
        FormatRow(state, onFormat)
        if (state.sizeText == null && !state.failed) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp))
        }
        Column(
            Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val enabled = !state.busy && !state.failed
            if (state.copyAndDelete) {
                ActionButton(R.drawable.ic_copy, R.string.export_copy_delete, stringResource(R.string.export_copy_delete_detail),
                    Kind.FILLED, enabled, actions.onCopyAndDelete)
            }
            val saveTo = if (state.folderAvailable) stringResource(R.string.export_save_detail, state.folder.path)
            else stringResource(R.string.export_save_detail_fallback, CopyFolder.DEFAULT.path, state.folder.path)
            ActionButton(R.drawable.ic_save, R.string.export_save, saveTo,
                if (state.copyAndDelete) Kind.TONAL else Kind.FILLED, enabled, actions.onSaveCopy)
            val replaceOk = state.replace == ReplaceState.Direct || state.replace == ReplaceState.AfterPrompt ||
                state.replace == ReplaceState.AskLocation
            // Replacing changes the original, so it does not look like the main action.
            ActionButton(R.drawable.ic_replace, R.string.export_replace, stringResource(replaceDetail(state.replace)),
                Kind.OUTLINED, enabled && replaceOk, actions.onReplace)
            ActionButton(R.drawable.ic_share, R.string.export_share, stringResource(R.string.export_share_detail), Kind.OUTLINED, enabled, actions.onShare)
            if (!state.copyAndDelete) {
                ActionButton(R.drawable.ic_copy, R.string.export_copy, stringResource(R.string.export_copy_detail), Kind.OUTLINED, enabled, actions.onCopy)
            }
        }
    }
}

private enum class Kind { FILLED, TONAL, OUTLINED }

@Composable
private fun FormatRow(state: ExportSheetState, onClick: () -> Unit) {
    val line = when {
        state.failed -> stringResource(failedLine(state.failure))
        else -> stringResource(
            R.string.export_format_line,
            (state.format?.exportFormat ?: ImageFormat.JPEG).label(),
            qualityLabel(state),
            state.sizeText ?: stringResource(R.string.export_size_calculating),
        ) + when {
            state.options.removeLocation && (state.hasLocation || state.removesHidden) -> " · " + stringResource(R.string.export_location_removed)
            state.hasLocation -> " · " + stringResource(R.string.export_location_kept)
            else -> ""
        }
    }
    // A filled field with a chevron, so that it reads as something to tap, not as a heading.
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.export_format_row), style = MaterialTheme.typography.bodyLarge)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            noteLine(state.note)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Full contrast: the chevron is what says "tap here".
        Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** The line for a failed export: what failed, why, what helps. */
@StringRes
private fun failedLine(kind: FailureKind?): Int = when (kind) {
    FailureKind.MEMORY -> R.string.export_failed_memory
    FailureKind.SPACE -> R.string.export_failed_space
    FailureKind.TOO_LARGE -> R.string.export_failed_large
    FailureKind.CORRUPT, FailureKind.UNSUPPORTED, FailureKind.UNREADABLE -> R.string.export_failed_source
    FailureKind.OTHER, null -> R.string.export_failed_line
}

/** A second line under the size, only when the size rule changed the quality visibly or could not be kept. */
@StringRes
private fun noteLine(note: SizeNote): Int? = when (note) {
    SizeNote.LOWERED_VISIBLY -> R.string.export_note_lowered
    SizeNote.STILL_LARGER -> R.string.export_note_larger
    else -> null
}

@Composable
private fun qualityLabel(state: ExportSheetState): String {
    val q = state.options.quality
    val format = state.format?.exportFormat ?: ImageFormat.JPEG
    return when {
        q == ExportQuality.SMALLER && format != ImageFormat.PNG -> stringResource(R.string.export_quality_smaller, ExportQuality.SMALLER.value)
        q is ExportQuality.Level && format != ImageFormat.PNG -> stringResource(R.string.export_quality_level, q.value)
        format == ImageFormat.JPEG -> stringResource(R.string.export_quality_optimal)
        else -> stringResource(R.string.export_quality_lossless)
    }
}

@StringRes
private fun replaceDetail(r: ReplaceState): Int = when (r) {
    ReplaceState.Checking -> R.string.export_replace_checking
    ReplaceState.Direct -> R.string.export_replace_direct
    ReplaceState.AfterPrompt -> R.string.export_replace_prompt
    ReplaceState.AskLocation -> R.string.export_replace_ask_location
    is ReplaceState.Unavailable -> when (r.reason) {
        Blocked.FORMAT_CHANGES -> R.string.export_replace_heic
        Blocked.CLOUD_PICKER -> R.string.export_replace_cloud
        Blocked.NO_WRITE_ACCESS -> R.string.export_replace_read_only
        Blocked.PERMISSION_LOST -> R.string.export_replace_revoked
        Blocked.SOURCE_GONE -> R.string.export_replace_gone
        Blocked.LOCATION_HIDDEN -> R.string.export_replace_location
        Blocked.NOT_IN_MEDIA_STORE, null -> R.string.export_replace_unknown
    }
}

private val ActionPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)

@Composable
private fun ActionButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    detail: String,
    kind: Kind,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(label))
                // A disabled button fades its text; the reason stays readable.
                val reasonColor = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant
                Text(detail, style = MaterialTheme.typography.bodySmall, color = reasonColor)
            }
        }
    }
    val modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    when (kind) {
        Kind.FILLED -> Button(onClick, modifier, enabled, contentPadding = ActionPadding) { content() }
        Kind.TONAL -> FilledTonalButton(onClick, modifier, enabled, contentPadding = ActionPadding) { content() }
        Kind.OUTLINED -> OutlinedButton(onClick, modifier, enabled, contentPadding = ActionPadding) { content() }
    }
}

@Composable
private fun FormatPage(state: ExportSheetState, onOptions: (ExportOptions) -> Unit, onBack: () -> Unit) {
    val title = stringResource(R.string.export_format_row)
    val format = state.format?.exportFormat ?: ImageFormat.JPEG
    val options = state.options
    Column(Modifier.semantics { paneTitle = title }) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.format_back))
            }
            Spacer(Modifier.size(8.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        val same = if (state.format == ImageFormat.HEIF) stringResource(R.string.format_heic) else stringResource(R.string.format_same, format.label())
        // The original's size appears once here; each option carries its own size in its detail line.
        Note(state.originalSizeText?.let { stringResource(R.string.format_detail_join, same, it) } ?: same)
        // PNG has no lossy mode: it is Optimal whatever is stored.
        val png = format == ImageFormat.PNG
        val picked = if (png) ExportQuality.Optimal else options.quality
        val calculating = stringResource(R.string.export_size_calculating)
        // The picked preset shows the size of the finished export, the other one its own.
        val optimalSize = (if (picked == ExportQuality.Optimal) state.sizeText ?: state.optimalSizeText else state.optimalSizeText) ?: calculating
        val smallerSize = if (picked == ExportQuality.SMALLER) state.sizeText ?: state.smallerSizeText else state.smallerSizeText
        Column(Modifier.selectableGroup()) {
            Choice(
                selected = picked == ExportQuality.Optimal,
                enabled = true,
                title = stringResource(R.string.export_quality_optimal),
                detail = stringResource(R.string.format_detail_join, stringResource(R.string.format_optimal_detail), optimalSize),
            ) { onOptions(options.copy(quality = ExportQuality.Optimal)) }
            Choice(
                selected = picked == ExportQuality.SMALLER,
                enabled = !png,
                title = stringResource(R.string.format_smaller),
                detail = if (png) stringResource(R.string.format_smaller_png)
                else stringResource(
                    R.string.format_detail_join,
                    stringResource(R.string.format_smaller_detail),
                    smallerSize?.let { stringResource(R.string.format_smaller_size, it, ExportQuality.SMALLER.value) } ?: calculating,
                ),
            ) { onOptions(options.copy(quality = ExportQuality.SMALLER)) }
        }
        // Lossless Optimal (PNG, WebP) stands at the better end of the slider and says so instead of a number.
        val lossless = picked == ExportQuality.Optimal && format != ImageFormat.JPEG
        QualitySlider(
            value = sliderValue(picked, format),
            sizeText = state.sizeText ?: calculating,
            valueText = if (lossless) stringResource(R.string.export_quality_lossless) else null,
            enabled = !png,
        ) { onOptions(options.copy(quality = ExportQuality.ofSlider(it, format))) }
        // A divider with nothing below reads as cut-off content, so it only separates the toggles.
        if (state.canKeepHdr || state.hasLocation || state.removesHidden) HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (state.canKeepHdr) {
            Toggle(stringResource(R.string.format_hdr), stringResource(R.string.format_hdr_detail), options.keepHdr) {
                onOptions(options.copy(keepHdr = it))
            }
        }
        if (state.hasLocation || state.removesHidden) {
            Toggle(stringResource(R.string.format_location), stringResource(R.string.format_location_detail), options.removeLocation) {
                onOptions(options.copy(removeLocation = it))
            }
        }
    }
}

@Composable
private fun Note(text: String, start: Dp = 24.dp) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = start, end = 24.dp, top = 4.dp, bottom = 8.dp),
    )
}

@Composable
internal fun Choice(selected: Boolean, enabled: Boolean, title: String, detail: String, modifier: Modifier = Modifier, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .then(modifier)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            val alpha = if (enabled) 1f else 0.38f
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
    }
}

/** Where the slider stands for [quality] of a photo exported as [format], null when no photo is open. */
internal fun sliderValue(quality: ExportQuality, format: ImageFormat?): Int = when (quality) {
    is ExportQuality.Level -> quality.value
    ExportQuality.Optimal -> if (format == null || format == ImageFormat.JPEG) EncodeSpec.OPTIMAL_JPEG_QUALITY else 100
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QualitySlider(
    value: Int,
    sizeText: String?,
    /** Stands for the number while the slider rests at [value]. */
    valueText: String? = null,
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    // The export runs again only on release; dragging just moves the number.
    // The state runs from 0 to 1 like the editor's sliders; 98 steps give the values 1 to 100.
    val state = remember(value) { SliderState(value = (value - 1) / 99f, steps = 98) }
    val shown = (1 + state.value * 99).roundToInt().coerceIn(1, 100)
    val label = stringResource(R.string.format_quality)
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(start = 64.dp, end = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            // The value and, for an open photo, the live size of that value, side by side.
            val number = valueText?.takeIf { shown == value } ?: "$shown"
            Text(if (sizeText == null) number else stringResource(R.string.format_detail_join, number, sizeText),
                style = MaterialTheme.typography.labelLarge, color = colors.primary.copy(alpha = if (enabled) 1f else 0.38f))
        }
        Slider(
            state = state,
            enabled = enabled,
            onValueChange = { state.value = it },
            // A touch that moves nothing changes nothing: lossless WebP stands at 100 and must not become lossy 100 by it.
            onValueChangeFinished = {
                val next = (1 + state.value * 99).roundToInt().coerceIn(1, 100)
                if (next != value) onChange(next)
            },
            modifier = Modifier.testTag("quality").semantics { contentDescription = label },
            track = { _ ->
                // Same track as the editor's sliders: the outline role keeps 3:1 against the surface.
                val pos = state.value
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val h = 6.dp.toPx()
                    val t = 2.dp.toPx()
                    drawRoundRect(colors.outline, Offset(0f, (size.height - t) / 2), Size(size.width, t), CornerRadius(t / 2))
                    val bar = if (enabled) colors.primary else colors.onSurface.copy(alpha = 0.38f)
                    drawRoundRect(bar, Offset(0f, (size.height - h) / 2), Size(pos * size.width, h), CornerRadius(h / 2))
                }
            },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.format_quality_smaller_end), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Spacer(Modifier.size(16.dp))
            Text(stringResource(R.string.format_quality_better_end), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

@Composable
internal fun Toggle(title: String, detail: String, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .then(modifier)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(16.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

private fun ImageFormat.label(): String = when (this) {
    ImageFormat.JPEG -> "JPEG"
    ImageFormat.PNG -> "PNG"
    ImageFormat.WEBP -> "WebP"
    ImageFormat.HEIF -> "HEIC"
}
