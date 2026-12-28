// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import de.wg.debuglog.DebugLog
import de.wg.fructus.Debug
import de.wg.fructus.R
import de.wg.fructus.core.codec.ExportQuality
import de.wg.fructus.core.io.CopyFolder
import de.wg.fructus.io.AppLanguage
import de.wg.fructus.io.Preferences

/**
 * The settings page over the editor. The editor stays composed underneath, so that
 * Back finds it as it was, zoom and scroll included. While the page is [open] it covers the whole window: touches
 * end on it, Compose leaves covered content out of the accessibility tree, and focus does not enter the editor.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WithSettings(
    open: Boolean,
    preferences: Preferences,
    onChoose: (Preferences) -> Unit,
    onClose: () -> Unit,
    onTour: () -> Unit = {},
    folderAvailable: Boolean = true,
    onPickFolder: () -> Unit = {},
    editor: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // The chain stays the same whether the page is open or not, so that nothing below is rebuilt.
        Box(Modifier.focusProperties { onEnter = { if (open) cancelFocusChange() } }.focusGroup()) {
            editor()
        }
        if (open) {
            BackHandler(onBack = onClose)
            SettingsScreen(preferences, onChoose, onClose, onTour, folderAvailable, onPickFolder)
        }
    }
}

/**
 * One page: where copies go, how an export starts, the language, the debug log, and the way back to the tour. Every choice is kept
 * at once. The export settings are the start values of the export sheet, where one photo can differ. Which settings
 * exist and why:
 * docs/development/decisions/settings.md.
 */
@Composable
fun SettingsScreen(
    preferences: Preferences,
    onChoose: (Preferences) -> Unit,
    onBack: () -> Unit,
    onTour: () -> Unit = {},
    folderAvailable: Boolean = true,
    onPickFolder: () -> Unit = {},
    debugLog: DebugLog = remember { Debug.log },
) {
    // The editor's own snackbar lies under this page, so the page has one.
    val snackbar = remember { SnackbarHostState() }
    val title = stringResource(R.string.settings_title)
    // A keyboard starts on the page; in touch mode the request does nothing.
    val start = remember { FocusRequester() }
    LaunchedEffect(Unit) { start.requestFocus() }
    Surface(Modifier.fillMaxSize().semantics { paneTitle = title; testTagsAsResourceId = true }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.focusRequester(start).testTag("settings-back")) {
                    Icon(painterResource(R.drawable.ic_back), stringResource(R.string.format_back))
                }
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                FolderRow(preferences.folder, folderAvailable, onPickFolder) { onChoose(preferences.copy(folder = CopyFolder.DEFAULT)) }
                HorizontalDivider(Modifier.padding(top = 8.dp))
                Header(R.string.settings_export)
                val quality = preferences.quality
                Column(Modifier.selectableGroup()) {
                    Choice(
                        selected = quality == ExportQuality.Optimal,
                        enabled = true,
                        title = stringResource(R.string.export_quality_optimal),
                        detail = stringResource(R.string.format_optimal_detail),
                        modifier = Modifier.testTag("quality-optimal"),
                    ) { onChoose(preferences.copy(quality = ExportQuality.Optimal)) }
                    Choice(
                        selected = quality == ExportQuality.SMALLER,
                        enabled = true,
                        title = stringResource(R.string.format_smaller),
                        detail = stringResource(R.string.settings_smaller_detail),
                        modifier = Modifier.testTag("quality-smaller"),
                    ) { onChoose(preferences.copy(quality = ExportQuality.SMALLER)) }
                }
                QualitySlider(sliderValue(quality, null), sizeText = null) {
                    onChoose(preferences.copy(quality = ExportQuality.ofSlider(it, null)))
                }
                Text(
                    stringResource(R.string.format_smaller_png),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 64.dp, end = 24.dp, top = 4.dp),
                )
                Toggle(
                    stringResource(R.string.format_location),
                    stringResource(R.string.settings_location_detail),
                    preferences.removeLocation,
                    Modifier.testTag("remove-location"),
                ) { onChoose(preferences.copy(removeLocation = it)) }
                Text(
                    stringResource(R.string.settings_export_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 16.dp),
                )
                HorizontalDivider()
                LanguageRow()
                Entry(stringResource(R.string.tour_title), stringResource(R.string.tour_replay_line),
                    Modifier.testTag("tour-replay"), onClick = onTour)
                // Rarely needed, so below everything else.
                HorizontalDivider()
                DebugLogRows(debugLog, snackbar)
            }
            SnackbarHost(snackbar)
        }
    }
}

@Composable
private fun Header(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** A row that opens something: what it is and, below, what is chosen. */
@Composable
internal fun Entry(title: String, detail: String, modifier: Modifier = Modifier, warning: String? = null, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(role = Role.Button, onClick = onClick)
            .then(modifier).padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (warning != null) Text(warning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

/** The folder for copies; a tap opens Android's folder picker. Another folder than the default has a way back. */
@Composable
private fun FolderRow(folder: CopyFolder, available: Boolean, onPick: () -> Unit, onDefault: () -> Unit) {
    val warning = if (available) null else stringResource(R.string.settings_folder_unavailable, CopyFolder.DEFAULT.path)
    Entry(stringResource(R.string.settings_folder), folder.path, Modifier.testTag("folder"), warning, onPick)
    if (folder != CopyFolder.DEFAULT) {
        TextButton(onClick = onDefault, modifier = Modifier.padding(start = 12.dp).testTag("folder-default")) {
            Text(stringResource(R.string.settings_folder_default, CopyFolder.DEFAULT.path))
        }
    }
}

/** The app's language; a tap opens the choice. What it shows is read from Android, never kept here. */
@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var chosen by remember(configuration) { mutableStateOf(AppLanguage.chosen(context)) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val system = stringResource(R.string.language_system)
    Entry(stringResource(R.string.settings_language), chosen?.let(AppLanguage::nameOf) ?: system, Modifier.testTag("language")) { asking = true }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.settings_language)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                (listOf(null) + AppLanguage.offered(context)).forEach { tag ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .selectable(tag == chosen, role = Role.RadioButton) {
                                asking = false
                                AppLanguage.choose(context, tag)
                                chosen = AppLanguage.chosen(context)
                            }
                            .testTag("language-" + (tag ?: "system")),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = tag == chosen, onClick = null)
                        Spacer(Modifier.size(16.dp))
                        Text(tag?.let(AppLanguage::nameOf) ?: system, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.language_cancel)) } },
    )
}
