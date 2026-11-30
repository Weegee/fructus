// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import de.wg.fructus.R
import de.wg.fructus.core.edit.Adjustment
import de.wg.fructus.core.edit.SliderMath

/**
 * One slider across the width with − and + for single steps (T-UI-4). The fill runs from the zero
 * mark to the value; a drag snaps to 0 near it. [onSlide] follows the finger, [onSlideEnd] commits.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdjustSlider(
    tool: Adjustment,
    value: Int,
    name: String,
    onSlide: (Int) -> Unit,
    onSlideEnd: () -> Unit,
    onStep: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val valueText = formatValue(value)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        IconButton(onClick = { onStep(-1) }, enabled = value > tool.min, modifier = Modifier.testTag("less")) {
            Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.slider_less))
        }
        val fraction = SliderMath.toFraction(tool, value)
        val state = remember(tool) { SliderState(value = fraction) }
        SideEffect { if (state.value != fraction) state.value = fraction }
        Slider(
            state = state,
            onValueChange = { onSlide(SliderMath.fromFraction(tool, it)) },
            onValueChangeFinished = onSlideEnd,
            modifier = Modifier.weight(1f).testTag("slider").semantics {
                contentDescription = name
                stateDescription = valueText
            },
            track = { _ ->
                val zero = SliderMath.toFraction(tool, 0)
                val pos = SliderMath.toFraction(tool, value)
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val h = 6.dp.toPx()
                    val y = (size.height - h) / 2
                    val r = CornerRadius(h / 2)
                    // The outline role keeps the track at 3:1 against the surface (T-UI-3).
                    val t = 2.dp.toPx()
                    drawRoundRect(colors.outline, Offset(0f, (size.height - t) / 2), Size(size.width, t), CornerRadius(t / 2))
                    val a = minOf(zero, pos) * size.width
                    val b = maxOf(zero, pos) * size.width
                    drawRoundRect(colors.primary, Offset(a, y), Size(b - a, h), r)
                    if (tool.min < 0) {
                        val x = zero * size.width
                        val w = 2.dp.toPx()
                        drawRect(colors.onSurfaceVariant, Offset(x - w / 2, 0f), Size(w, size.height))
                    }
                }
            },
        )
        IconButton(onClick = { onStep(1) }, enabled = value < tool.max, modifier = Modifier.testTag("more")) {
            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.slider_more))
        }
    }
}
