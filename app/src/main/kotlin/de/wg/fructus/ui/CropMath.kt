// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import androidx.compose.animation.core.AnimationVector3D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import de.wg.fructus.core.edit.Crop
import de.wg.fructus.core.edit.CropHandle
import de.wg.fructus.core.edit.CropRect
import de.wg.fructus.core.edit.ImageSize
import kotlin.math.abs
import kotlin.math.min

/**
 * How the crop canvas looks at the picture: [scale] screen pixels per pixel of the upright image,
 * and the point ([cx], [cy]) of the turned picture, measured from the image centre in upright
 * pixels, that sits in the middle of the canvas.
 */
internal data class CropView(val scale: Float, val cx: Float, val cy: Float) {
    companion object {
        val Converter = TwoWayConverter<CropView, AnimationVector3D>(
            { AnimationVector3D(it.scale, it.cx, it.cy) },
            { CropView(it.v1, it.v2, it.v3) },
        )
    }
}

/** The view that shows [rect] as large as the canvas allows, centred, with [margin] pixels around. */
internal fun fitView(rect: CropRect, width: Float, height: Float, margin: Float): CropView {
    val s = min((width - 2 * margin) / rect.width.toFloat(), (height - 2 * margin) / rect.height.toFloat())
    return CropView(s.coerceAtLeast(1e-3f), rect.centerX.toFloat(), rect.centerY.toFloat())
}

/** The crop frame on a canvas of [width] x [height] pixels. */
internal fun frameOnScreen(rect: CropRect, view: CropView, width: Float, height: Float): Rect {
    fun x(p: Double) = width / 2 + view.scale * (p.toFloat() - view.cx)
    fun y(p: Double) = height / 2 + view.scale * (p.toFloat() - view.cy)
    return Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))
}

/**
 * The handle under [p]: a corner within half of [touch] in both directions, else an edge within
 * half of [touch] of the line. Null where the point is on no handle (inside or outside the frame).
 */
internal fun hitHandle(frame: Rect, p: Offset, touch: Float): CropHandle? {
    val r = touch / 2
    val corners = listOf(
        CropHandle.TOP_LEFT to frame.topLeft, CropHandle.TOP_RIGHT to frame.topRight,
        CropHandle.BOTTOM_LEFT to frame.bottomLeft, CropHandle.BOTTOM_RIGHT to frame.bottomRight,
    )
    corners.filter { (_, c) -> abs(p.x - c.x) <= r && abs(p.y - c.y) <= r }
        .minByOrNull { (_, c) -> (p - c).getDistanceSquared() }?.let { return it.first }
    val inX = p.x in (frame.left - r)..(frame.right + r)
    val inY = p.y in (frame.top - r)..(frame.bottom + r)
    val sides = listOf(
        Triple(CropHandle.LEFT, abs(p.x - frame.left), inY), Triple(CropHandle.RIGHT, abs(p.x - frame.right), inY),
        Triple(CropHandle.TOP, abs(p.y - frame.top), inX), Triple(CropHandle.BOTTOM, abs(p.y - frame.bottom), inX),
    )
    return sides.filter { it.third && it.second <= r }.minByOrNull { it.second }?.first
}

/** True when the frame is wider than high; null follows the image. */
internal fun Crop.effectiveLandscape(upright: ImageSize): Boolean = landscape ?: (upright.width >= upright.height)
