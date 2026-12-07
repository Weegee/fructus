// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.view.Surface
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Intent extra of the debug build that picks the [PreviewPath]: `adb shell am start -n ... --es preview_path surface|bitmap|auto`. */
const val EXTRA_PREVIEW_PATH = "preview_path"

/** Which way the live preview reaches the screen; the debug switch of the phone test (see `PreviewPath.parse`). */
enum class PreviewPath {
    /** The surface when it works, else the bitmap. */
    AUTO,

    /** The renderer draws straight to a surface in the editor: no readback and no bitmap upload per update. */
    SURFACE,

    /** The renderer reads the picture back into a bitmap that Compose draws: the path before the surface. */
    BITMAP,
    ;

    companion object {
        /** `surface`, `bitmap` or anything else (auto); case does not matter. */
        fun parse(text: String?): PreviewPath = entries.firstOrNull { it.name.equals(text, ignoreCase = true) } ?: AUTO
    }
}

/**
 * What the editor needs from the render side to show the preview on a surface. The view model implements it; a
 * screen without one (a test) shows the bitmap as before.
 */
interface PreviewSurfaceHost {
    /** Whether the editor should offer a surface: not forced to bitmap and not failed. */
    val wanted: Boolean

    /** Size of the last picture drawn to the surface; null while the bitmap shows (before the first frame, a source the surface cannot show, a failure). */
    val frameSize: IntSize?

    /** The surface exists: the renderer may draw to it from now on. */
    fun attach(surface: Surface)

    /**
     * The surface goes away: the renderer is told to let go of it, on its own thread, and this returns at once. A frame
     * in flight may fail on the vanishing surface; that is not a failure of the surface path.
     */
    fun detach()
}

/**
 * The surface of the zero-copy preview: a texture view of the size of the picture, which the renderer draws to, so
 * that the display scales it and the editor moves it like any other layer (zoom, pan, Compare). [visible] false
 * keeps it alive and hides it, so Compare does not tear the surface down.
 */
@Composable
fun PreviewSurface(host: PreviewSurfaceHost, bufferSize: IntSize, visible: Boolean, modifier: Modifier = Modifier) {
    // A new view after every stop and start: the old one keeps its surface but shows nothing once the app was in the
    // background, until the renderer draws again, which it would not do without an edit. The new one gets a new surface,
    // which the view model draws to at once.
    key(restartCount()) {
        AndroidEmbeddedExternalSurface(
            // The view takes the picture's shape and the largest size that fits: the buffer is stretched over it, never cut.
            modifier = modifier.fitting(bufferSize).alpha(if (visible) 1f else 0f),
            isOpaque = false,
            surfaceSize = bufferSize,
        ) {
            onSurface { surface, _, _ ->
                host.attach(surface)
                surface.onDestroyed { host.detach() }
            }
        }
    }
}

/** How often the activity started again after a stop since this composition began. */
@Composable
private fun restartCount(): Int {
    val owner = LocalLifecycleOwner.current
    var count by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        var stopped = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) stopped = true
            else if (event == Lifecycle.Event.ON_START && stopped) {
                stopped = false
                count++
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return count
}

/** Measures to the largest size inside the constraints that has the aspect ratio of [size]. */
private fun Modifier.fitting(size: IntSize): Modifier = layout { measurable, constraints ->
    val ratio = size.width.toFloat() / size.height.coerceAtLeast(1)
    val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else size.width
    val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight else size.height
    val width = minOf(maxW.toFloat(), maxH * ratio).toInt().coerceAtLeast(1)
    val height = (width / ratio).toInt().coerceAtLeast(1)
    val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(width, height))
    layout(width, height) { placeable.place(0, 0) }
}
