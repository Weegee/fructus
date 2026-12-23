// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import de.wg.fructus.R

/**
 * The settings page over the editor (variant B of the Auto style). The editor stays composed underneath, so that
 * Back finds it as it was, zoom and scroll included. While the page is [open] it covers the whole window: touches
 * end on it, Compose leaves covered content out of the accessibility tree, and focus does not enter the editor.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WithSettings(
    open: Boolean,
    style: AutoStyle,
    onStyle: (AutoStyle) -> Unit,
    onClose: () -> Unit,
    onTour: () -> Unit = {},
    editor: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // The chain stays the same whether the page is open or not, so that nothing below is rebuilt.
        Box(Modifier.focusProperties { onEnter = { if (open) cancelFocusChange() } }.focusGroup()) {
            editor()
        }
        if (open) {
            BackHandler(onBack = onClose)
            SettingsScreen(style, onStyle, onClose, onTour)
        }
    }
}

/**
 * One page: the Auto style and the way back to the tour. A chosen style is kept at once; it leaves the open
 * photo as it is.
 */
@Composable
fun SettingsScreen(style: AutoStyle, onStyle: (AutoStyle) -> Unit, onBack: () -> Unit, onTour: () -> Unit = {}) {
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
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(
                    stringResource(R.string.auto_style),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                )
                AutoStyle.entries.forEach { entry ->
                    val on = entry == style
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 72.dp).chosen(on, MaterialTheme.colorScheme.primary)
                            .selectable(selected = on, role = Role.RadioButton) { onStyle(entry) }
                            .testTag("style-" + entry.method)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = on, onClick = null)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(entry.title), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(entry.line), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(role = Role.Button, onClick = onTour)
                        .testTag("tour-replay").padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(stringResource(R.string.tour_title), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.tour_replay_line), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
