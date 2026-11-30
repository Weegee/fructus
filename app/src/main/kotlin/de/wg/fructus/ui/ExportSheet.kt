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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.material3.ModalBottomSheetProperties
import de.wg.fructus.R
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.codec.ImageFormat
import de.wg.fructus.core.io.Blocked
import de.wg.fructus.io.ExportOptions
import kotlin.math.roundToInt

/** Whether and how "Replace original" works for the open image. */
sealed interface ReplaceState {
    data object Checking : ReplaceState
    data object Direct : ReplaceState
    data object AfterPrompt : ReplaceState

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
    val originalSizeText: String? = null,
    /** The source has a gainmap that the export can keep. */
    val canKeepHdr: Boolean = false,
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
        // Back closes the second page first, then the sheet.
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !formatPage),
    ) {
        BackHandler(enabled = formatPage) { formatPage = false }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (formatPage) FormatPage(state, actions.onOptions, onBack = { formatPage = false })
            else MainPage(state, actions, onFormat = { formatPage = true })
        }
    }
}

@Composable
private fun MainPage(state: ExportSheetState, actions: ExportActions, onFormat: () -> Unit) {
    val title = stringResource(R.string.export_title)
    Column(Modifier.semantics { paneTitle = title }) {
        FormatRow(state, onFormat)
        if (state.sizeText == null && !state.failed) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp))
        }
        Column(
            Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val enabled = !state.busy && !state.failed
            if (state.copyAndDelete) {
                ActionButton(R.drawable.ic_copy, R.string.export_copy_delete, stringResource(R.string.export_copy_delete_detail),
                    filled = true, enabled, actions.onCopyAndDelete)
            }
            ActionButton(R.drawable.ic_save, R.string.export_save, stringResource(R.string.export_save_detail),
                filled = !state.copyAndDelete, enabled, actions.onSaveCopy)
            val replaceOk = state.replace == ReplaceState.Direct || state.replace == ReplaceState.AfterPrompt
            ActionButton(R.drawable.ic_replace, R.string.export_replace, stringResource(replaceDetail(state.replace)),
                filled = false, enabled && replaceOk, actions.onReplace)
            OutlinedAction(R.drawable.ic_share, R.string.export_share, enabled, actions.onShare)
            if (!state.copyAndDelete) OutlinedAction(R.drawable.ic_copy, R.string.export_copy, enabled, actions.onCopy)
        }
    }
}

@Composable
private fun FormatRow(state: ExportSheetState, onClick: () -> Unit) {
    val line = when {
        state.failed -> stringResource(R.string.export_failed_line)
        else -> stringResource(
            R.string.export_format_line,
            (state.format?.exportFormat ?: ImageFormat.JPEG).label(),
            qualityLabel(state),
            state.sizeText ?: stringResource(R.string.export_size_calculating),
        ) + if (state.options.removeLocation) " · " + stringResource(R.string.export_no_location) else ""
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.export_format_row), style = MaterialTheme.typography.bodyLarge)
            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun qualityLabel(state: ExportSheetState): String {
    val q = state.options.quality
    val format = state.format?.exportFormat ?: ImageFormat.JPEG
    return when {
        q is ExportQuality.Smaller && format != ImageFormat.PNG -> stringResource(R.string.export_quality_smaller, q.value)
        format == ImageFormat.JPEG -> stringResource(R.string.export_quality_optimal)
        else -> stringResource(R.string.export_quality_lossless)
    }
}

@StringRes
private fun replaceDetail(r: ReplaceState): Int = when (r) {
    ReplaceState.Checking -> R.string.export_replace_checking
    ReplaceState.Direct -> R.string.export_replace_direct
    ReplaceState.AfterPrompt -> R.string.export_replace_prompt
    is ReplaceState.Unavailable -> when (r.reason) {
        Blocked.FORMAT_CHANGES -> R.string.export_replace_heic
        Blocked.READ_ONLY_PICKER -> R.string.export_replace_picker
        Blocked.NO_WRITE_ACCESS -> R.string.export_replace_read_only
        Blocked.PERMISSION_LOST -> R.string.export_replace_revoked
        Blocked.SOURCE_GONE -> R.string.export_replace_gone
        Blocked.NOT_IN_MEDIA_STORE, null -> R.string.export_replace_unknown
    }
}

private val ActionPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)

@Composable
private fun ActionButton(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    detail: String,
    filled: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(label))
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    if (filled) {
        Button(onClick, modifier, enabled, contentPadding = ActionPadding) { content() }
    } else {
        FilledTonalButton(onClick, modifier, enabled, contentPadding = ActionPadding) { content() }
    }
}

@Composable
private fun OutlinedAction(@DrawableRes icon: Int, @StringRes label: Int, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, contentPadding = ActionPadding) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null)
            Spacer(Modifier.size(16.dp))
            Text(stringResource(label), Modifier.weight(1f))
        }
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
        Note(if (state.format == ImageFormat.HEIF) stringResource(R.string.format_heic) else stringResource(R.string.format_same, format.label()))
        val smallerOk = format != ImageFormat.PNG
        val smaller = (options.quality as? ExportQuality.Smaller)?.takeIf { smallerOk }
        val size = state.sizeText
        // The size belongs to the picked option, so it sits right under it.
        val sizeNote: @Composable () -> Unit = {
            Note(
                if (size == null) stringResource(R.string.export_size_calculating)
                else if (state.originalSizeText != null) stringResource(R.string.format_size, size, state.originalSizeText)
                else size,
                start = 64.dp,
            )
        }
        Column(Modifier.selectableGroup()) {
            Choice(
                selected = smaller == null,
                enabled = true,
                title = stringResource(R.string.export_quality_optimal),
                detail = stringResource(R.string.format_optimal_detail),
            ) { onOptions(options.copy(quality = ExportQuality.Optimal)) }
            if (smaller == null) sizeNote()
            Choice(
                selected = smaller != null,
                enabled = smallerOk,
                title = stringResource(R.string.format_smaller),
                detail = stringResource(if (smallerOk) R.string.format_smaller_detail else R.string.format_smaller_png),
            ) { onOptions(options.copy(quality = ExportQuality.Smaller(DEFAULT_SMALLER))) }
        }
        if (smaller != null) {
            QualitySlider(smaller.value) { onOptions(options.copy(quality = ExportQuality.Smaller(it))) }
            sizeNote()
        }
        HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (state.canKeepHdr) {
            Toggle(stringResource(R.string.format_hdr), stringResource(R.string.format_hdr_detail), options.keepHdr) {
                onOptions(options.copy(keepHdr = it))
            }
        }
        Toggle(stringResource(R.string.format_location), stringResource(R.string.format_location_detail), options.removeLocation) {
            onOptions(options.copy(removeLocation = it))
        }
    }
}

/** Proposed "Smaller" value until M4's quality search runs on the device (PLAN 6.7). */
private const val DEFAULT_SMALLER = 80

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
private fun Choice(selected: Boolean, enabled: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualitySlider(value: Int, onChange: (Int) -> Unit) {
    // The export runs again only on release; dragging just moves the number.
    // The state runs from 0 to 1 like the editor's sliders; 98 steps give the values 1 to 100.
    val state = remember(value) { SliderState(value = (value - 1) / 99f, steps = 98) }
    val shown = (1 + state.value * 99).roundToInt().coerceIn(1, 100)
    val label = stringResource(R.string.format_quality)
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(start = 64.dp, end = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(shown.toString(), style = MaterialTheme.typography.labelLarge, color = colors.primary)
        }
        Slider(
            state = state,
            onValueChange = { state.value = it },
            onValueChangeFinished = { onChange((1 + state.value * 99).roundToInt().coerceIn(1, 100)) },
            modifier = Modifier.testTag("quality").semantics { contentDescription = label },
            track = { _ ->
                // Same track as the editor's sliders: the outline role keeps 3:1 against the surface.
                val pos = state.value
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val h = 6.dp.toPx()
                    val t = 2.dp.toPx()
                    drawRoundRect(colors.outline, Offset(0f, (size.height - t) / 2), Size(size.width, t), CornerRadius(t / 2))
                    drawRoundRect(colors.primary, Offset(0f, (size.height - h) / 2), Size(pos * size.width, h), CornerRadius(h / 2))
                }
            },
        )
    }
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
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
