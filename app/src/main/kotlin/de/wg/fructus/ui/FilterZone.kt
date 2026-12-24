// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.wg.fructus.R
import de.wg.fructus.core.render.FilterKeys
import kotlin.math.roundToInt

/** The display name of a filter key; the names are English adjectives in every language. */
@StringRes
fun filterNameRes(key: String): Int = when (key) {
    "athletic" -> R.string.filter_name_athletic
    "bright" -> R.string.filter_name_bright
    "strong" -> R.string.filter_name_strong
    "sunny" -> R.string.filter_name_sunny
    "cold" -> R.string.filter_name_cold
    "moody" -> R.string.filter_name_moody
    "analog" -> R.string.filter_name_analog
    "matte" -> R.string.filter_name_matte
    "airy" -> R.string.filter_name_airy
    "rosy" -> R.string.filter_name_rosy
    "gritty" -> R.string.filter_name_gritty
    "nostalgic" -> R.string.filter_name_nostalgic
    "retro" -> R.string.filter_name_retro
    "classic" -> R.string.filter_name_classic
    "dark" -> R.string.filter_name_dark
    else -> error("no name for the filter $key")
}

/** The filter strip: one row of looks, "None" first (variant A). */
@Composable
fun FilterRow(controller: EditorController, thumbnails: Map<String, Bitmap>) {
    val keys = remember { listOf<String?>(null) + FilterKeys.ALL }
    // Derived, so that dragging the strength does not recompose the strip.
    val chosen by remember(controller) { derivedStateOf { controller.live.filter } }
    val state = rememberLazyListState()
    // The strip opens at the chosen look, so it is on show after a draft is opened.
    LaunchedEffect(Unit) { keys.indexOf(chosen).let { if (it > 1) state.scrollToItem(it - 1) } }
    LazyRow(
        state = state,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("filters"),
    ) {
        itemsIndexed(keys) { _, key -> FilterTile(key, key == chosen, key?.let { thumbnails[it] }, controller) }
    }
}

@Composable
private fun FilterTile(key: String?, on: Boolean, thumbnail: Bitmap?, controller: EditorController) {
    val colors = MaterialTheme.colorScheme
    val name = if (key == null) stringResource(R.string.filter_none) else stringResource(filterNameRes(key))
    val description = when {
        key == null && on -> stringResource(R.string.filter_none_selected)
        key == null -> stringResource(R.string.filter_none_not_selected)
        on -> stringResource(R.string.filter_tile_selected, name)
        else -> stringResource(R.string.filter_tile_not_selected, name)
    }
    val image = remember(thumbnail) { thumbnail?.asImageBitmap() }
    Column(
        Modifier.width(92.dp).clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.RadioButton) { controller.selectFilter(key) }
            .semantics(mergeDescendants = true) {
                selected = on
                contentDescription = description
            }
            .padding(horizontal = 2.dp, vertical = 4.dp)
            .testTag("filter-${key ?: "none"}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // A 3 dp ring and a check mark show the choice, so it does not rest on colour alone.
        val shape = MaterialTheme.shapes.medium
        Box(
            Modifier.size(width = 88.dp, height = 66.dp).clip(shape)
                .background(colors.surfaceContainerHigh)
                .then(if (on) Modifier.border(BorderStroke(3.dp, colors.primary), shape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (key == null) {
                Icon(painterResource(R.drawable.ic_filter_none), null, tint = colors.onSurfaceVariant, modifier = Modifier.size(32.dp))
            } else if (image != null) {
                Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            }
            if (on) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).clip(CircleShape).background(colors.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_check), null, tint = colors.onPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }
        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = colors.onSurface,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** The strength slider below the strip; it stays in place and is off while no filter is chosen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterStrengthZone(controller: EditorController) {
    val live = controller.live
    val enabled = live.filter != null
    val value = live.filterStrength
    val description = stringResource(R.string.filter_strength_description, value)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.filter_strength), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
            val reset = stringResource(R.string.filter_strength_reset, value)
            TextButton(
                onClick = { controller.setFilterStrength(100) },
                enabled = enabled && value != 100,
                modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = reset }.testTag("value"),
            ) {
                Text(stringResource(R.string.filter_strength_value, value), style = MaterialTheme.typography.titleMedium)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = { controller.setFilterStrength((value - 1).coerceAtLeast(0)) }, enabled = enabled && value > 0,
                modifier = Modifier.testTag("less")) {
                Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.slider_less))
            }
            val state = remember { SliderState(value = value / 100f) }
            SideEffect { if ((state.value * 100).roundToInt() != value) state.value = value / 100f }
            Slider(
                state = state,
                enabled = enabled,
                onValueChange = { controller.slideFilterStrength((it * 100).roundToInt()) },
                onValueChangeFinished = controller::commitPending,
                modifier = Modifier.weight(1f).testTag("slider").semantics {
                    contentDescription = description
                    stateDescription = "$value %"
                },
            )
            IconButton(onClick = { controller.setFilterStrength((value + 1).coerceAtMost(100)) }, enabled = enabled && value < 100,
                modifier = Modifier.testTag("more")) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.slider_more))
            }
        }
    }
}
