// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import de.wg.fructus.R

/**
 * The menu on a long press of Auto: the styles, the one in use marked. It opens upwards, as the slider and the
 * area bar below Auto stay in view that way; a tap outside and Back close it. Where the space above is short
 * (landscape, large text), it reaches down over Auto and scrolls only when the window is too low for it.
 */
@Composable
internal fun AutoStyleMenu(style: AutoStyle, onDismiss: () -> Unit, onChoose: (AutoStyle) -> Unit) {
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(margin) { AboveAnchor(margin) }
    Popup(popupPositionProvider = position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val title = stringResource(R.string.auto_style)
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 6.dp,
            modifier = Modifier.width(304.dp).heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.9f).dp)
                .semantics { paneTitle = title; testTagsAsResourceId = true }.testTag("auto-menu"),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp).selectableGroup()) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp).semantics { heading() })
                AutoStyle.entries.forEach { entry ->
                    val on = entry == style
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).chosen(on, MaterialTheme.colorScheme.primary)
                            .selectable(selected = on, role = Role.RadioButton) { onChoose(entry) }
                            .testTag("menu-" + entry.method)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(24.dp)) {
                            if (on) Icon(painterResource(R.drawable.ic_check), null, tint = MaterialTheme.colorScheme.primary)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(entry.title), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(entry.line), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Above the anchor, at its start edge, held inside the window with [margin] to its sides. */
private class AboveAnchor(private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height - margin).coerceAtLeast(0)
        return IntOffset(x.coerceIn(minOf(margin, maxX), maxX), (anchorBounds.top - popupContentSize.height).coerceIn(0, maxY))
    }
}
