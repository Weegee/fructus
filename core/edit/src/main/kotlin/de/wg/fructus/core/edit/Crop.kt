// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.edit

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Frame shapes of the crop area (PLAN 2.5). [w]:[h] is the landscape form. */
enum class AspectRatio(val key: String, val w: Int, val h: Int) {
    ORIGINAL("original", 0, 0),
    FREE("free", 0, 0),
    SQUARE("square", 1, 1),
    R4_3("4:3", 4, 3),
    R3_2("3:2", 3, 2),
    R16_9("16:9", 16, 9),
    R5_4("5:4", 5, 4),
    R7_5("7:5", 7, 5),
    ;

    companion object {
        fun ofKey(key: String?): AspectRatio? = entries.firstOrNull { it.key == key }
    }
}

/** Width and height of an image in pixels. */
data class ImageSize(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "size must be positive: ${width}x$height" }
    }
}

/** Whole pixels of the crop in the frame of the upright image; see [Crop.pixels]. */
data class CropPixels(val left: Int, val top: Int, val width: Int, val height: Int)

/** A crop rectangle in pixels of the upright image, measured from its centre. */
data class CropRect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top
    val centerX: Double get() = (left + right) / 2
    val centerY: Double get() = (top + bottom) / 2
}

/** The eight handles of the crop frame. [dx] and [dy] say which edges a handle moves. */
enum class CropHandle(val dx: Int, val dy: Int) {
    LEFT(-1, 0), TOP(0, -1), RIGHT(1, 0), BOTTOM(0, 1),
    TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1),
}

/**
 * Geometry of one edit (PLAN 2.5, render step 12), independent of the image size.
 *
 * The source is turned [quarterTurns] times clockwise and then mirrored left to right when
 * [mirror] is set: that is the upright image, W wide and H high. It is turned [angleTenths]
 * tenths of a degree clockwise about its centre. The crop is an upright rectangle in that
 * turned picture: its centre lies [centerX] W right of and [centerY] H below the image centre,
 * and it is [width] W wide and [height] H high, all in millionths ([UNIT]). Every operation
 * here keeps the crop inside the turned image, so the export never shows an empty corner.
 */
data class Crop(
    val quarterTurns: Int = 0,
    val mirror: Boolean = false,
    val angleTenths: Int = 0,
    val aspect: AspectRatio = AspectRatio.FREE,
    /** True for a frame wider than high, false for higher than wide, null to follow the image. */
    val landscape: Boolean? = null,
    val centerX: Int = 0,
    val centerY: Int = 0,
    val width: Int = UNIT,
    val height: Int = UNIT,
) {
    init {
        require(quarterTurns in 0..3) { "quarterTurns $quarterTurns not in 0..3" }
        require(angleTenths in -MAX_ANGLE_TENTHS..MAX_ANGLE_TENTHS) { "angle $angleTenths out of range" }
        require(width in 1..UNIT && height in 1..UNIT) { "crop size $width x $height out of range" }
    }

    /** True when the image is shown as it came: no turn, mirror, angle or crop. */
    val isDefault: Boolean get() = this == Crop()

    /** The angle in degrees, clockwise. */
    val angleDegrees: Double get() = angleTenths / 10.0

    /** Size of the upright image for a source of [source] size. */
    fun upright(source: ImageSize): ImageSize =
        if (quarterTurns % 2 == 1) ImageSize(source.height, source.width) else source

    /** The crop in pixels of an upright image of [size], measured from its centre. */
    fun rect(size: ImageSize): CropRect {
        val w = width.toDouble() / UNIT * size.width
        val h = height.toDouble() / UNIT * size.height
        val cx = centerX.toDouble() / UNIT * size.width
        val cy = centerY.toDouble() / UNIT * size.height
        return CropRect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    /**
     * The export in whole pixels: its size and the position of its top left corner in the
     * upright image (T-RES-1). Without an angle the crop is cut from whole pixels exactly.
     */
    fun pixels(size: ImageSize): CropPixels {
        val r = rect(size)
        val w = r.width.roundToInt().coerceIn(1, size.width)
        val h = r.height.roundToInt().coerceIn(1, size.height)
        val left = (size.width / 2.0 + r.centerX - w / 2.0).roundToInt()
        val top = (size.height / 2.0 + r.centerY - h / 2.0).roundToInt()
        if (angleTenths != 0) return CropPixels(left, top, w, h)
        return CropPixels(left.coerceIn(0, size.width - w), top.coerceIn(0, size.height - h), w, h)
    }

    /** Width to height of the frame when it is locked, null for [AspectRatio.FREE]. */
    fun lockedRatio(size: ImageSize): Double? = ratioOf(aspect, landscape, size)

    /** True when the crop lies inside the turned upright image of [size]. */
    fun fits(size: ImageSize): Boolean = Frame(size, angleTenths, inside = false).fits(rect(size))

    /** Turns the whole picture a quarter to the left (counterclockwise); the crop turns along. */
    fun rotatedLeft(): Crop = copy(
        quarterTurns = Math.floorMod(quarterTurns + if (mirror) 1 else -1, 4),
        landscape = landscape?.not(),
        centerX = centerY,
        centerY = -centerX,
        width = height,
        height = width,
    )

    /** Mirrors the whole picture left to right; the crop and the angle mirror along. */
    fun mirrored(): Crop = copy(mirror = !mirror, angleTenths = -angleTenths, centerX = -centerX)

    /**
     * The crop at a new angle, from [this] crop as it was when the drag began. It keeps its
     * centre and shape and shrinks just enough to fit; when even that cannot fit, it shrinks
     * towards the image centre. Dragging back to the old angle restores the old crop.
     */
    fun withAngle(tenths: Int, size: ImageSize, minPx: Double = MIN_PX): Crop {
        val t = tenths.coerceIn(-MAX_ANGLE_TENTHS, MAX_ANGLE_TENTHS)
        val frame = Frame(size, t)
        val r = rect(size)
        if (frame.fits(r)) return copy(angleTenths = t)
        val ratio = r.width / r.height
        val half = frame.maxHalfWidth(ratio, r.centerX, r.centerY)
        val fitted = if (half != null && half * 2 >= minPx && half * 2 / ratio >= minPx) {
            CropRect(r.centerX - half, r.centerY - half / ratio, r.centerX + half, r.centerY + half / ratio)
        } else {
            val s = largest { s -> frame.fits(scaled(r, s)) }
            scaled(r, s)
        }
        return copy(angleTenths = t).withRect(fitted, size)
    }

    /**
     * A new frame shape: the largest frame of that shape at the image centre. [AspectRatio.FREE]
     * keeps the frame and only unlocks it.
     */
    fun withAspect(aspect: AspectRatio, landscape: Boolean?, size: ImageSize): Crop {
        val next = copy(aspect = aspect, landscape = landscape)
        val ratio = next.lockedRatio(size) ?: return next
        val half = Frame(size, angleTenths).maxHalfWidth(ratio, 0.0, 0.0) ?: return next
        return next.withRect(CropRect(-half, -half / ratio, half, half / ratio), size)
    }

    /** Moves the crop by [dx], [dy] pixels of the upright image; it stops at the image edge. */
    fun moved(dx: Double, dy: Double, size: ImageSize): Crop {
        val r = rect(size)
        val frame = Frame(size, angleTenths)
        val (cx, cy) = frame.clampCenter(r, r.centerX + dx, r.centerY + dy)
        return withRect(CropRect(cx - r.width / 2, cy - r.height / 2, cx + r.width / 2, cy + r.height / 2), size)
    }

    /**
     * Drags [handle] by [dx], [dy] pixels of the upright image, starting from [this] crop as it
     * was when the drag began. A locked shape keeps its ratio; the opposite corner or edge stays.
     * The crop stops at the edge of the turned image and at [minPx] pixels.
     */
    fun resized(handle: CropHandle, dx: Double, dy: Double, size: ImageSize, minPx: Double = MIN_PX): Crop {
        val base = rect(size)
        val frame = Frame(size, angleTenths)
        val ratio = lockedRatio(size)
        val target = if (ratio == null) dragFree(base, handle, dx, dy, minPx) else dragLocked(base, handle, dx, dy, ratio, minPx)
        val fitted = if (ratio == null && handle.dx != 0 && handle.dy != 0) {
            // corner of a free frame: x and y stop at the edge independently
            val xOnly = towards(frame, base, base.copy(left = target.left, right = target.right))
            towards(frame, xOnly, xOnly.copy(top = target.top, bottom = target.bottom))
        } else {
            towards(frame, base, target)
        }
        return withRect(fitted, size)
    }

    /** Stores [r] in millionths, rounding the size down so that the crop still fits. */
    fun withRect(r: CropRect, size: ImageSize): Crop = copy(
        centerX = (r.centerX / size.width * UNIT).roundToInt(),
        centerY = (r.centerY / size.height * UNIT).roundToInt(),
        width = floor(r.width / size.width * UNIT).toInt().coerceIn(1, UNIT),
        height = floor(r.height / size.height * UNIT).toInt().coerceIn(1, UNIT),
    )

    companion object {
        /** Millionths: the unit of the crop rectangle. */
        const val UNIT = 1_000_000

        /** Straightening goes up to 45 degrees either way. */
        const val MAX_ANGLE_TENTHS = 450

        /** Smallest crop side in pixels of the upright image. */
        const val MIN_PX = 16.0

        fun ratioOf(aspect: AspectRatio, landscape: Boolean?, size: ImageSize): Double? {
            val wide = landscape ?: (size.width >= size.height)
            val (a, b) = when (aspect) {
                AspectRatio.FREE -> return null
                AspectRatio.ORIGINAL -> max(size.width, size.height).toDouble() to min(size.width, size.height).toDouble()
                else -> aspect.w.toDouble() to aspect.h.toDouble()
            }
            return if (wide) a / b else b / a
        }

        private fun scaled(r: CropRect, s: Double) = CropRect(r.left * s, r.top * s, r.right * s, r.bottom * s)

        private fun lerp(a: CropRect, b: CropRect, t: Double) = CropRect(
            a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t,
            a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t,
        )

        /** The largest t in 0..1 for which [ok] holds, assuming it holds on an interval from 0. */
        private fun largest(ok: (Double) -> Boolean): Double {
            if (ok(1.0)) return 1.0
            var lo = 0.0
            var hi = 1.0
            repeat(48) {
                val mid = (lo + hi) / 2
                if (ok(mid)) lo = mid else hi = mid
            }
            return lo
        }

        /** Goes from [from] towards [to] as far as the crop still fits. */
        private fun towards(frame: Frame, from: CropRect, to: CropRect): CropRect =
            lerp(from, to, largest { frame.fits(lerp(from, to, it)) })

        private fun dragFree(b: CropRect, h: CropHandle, dx: Double, dy: Double, minPx: Double): CropRect {
            var (l, t, r, bo) = listOf(b.left, b.top, b.right, b.bottom)
            if (h.dx < 0) l = min(l + dx, r - minPx)
            if (h.dx > 0) r = max(r + dx, l + minPx)
            if (h.dy < 0) t = min(t + dy, bo - minPx)
            if (h.dy > 0) bo = max(bo + dy, t + minPx)
            return CropRect(l, t, r, bo)
        }

        private fun dragLocked(b: CropRect, h: CropHandle, dx: Double, dy: Double, ratio: Double, minPx: Double): CropRect {
            val minW = max(minPx, minPx * ratio)
            if (h.dx != 0 && h.dy != 0) {
                // the corner moves along the diagonal from the opposite corner
                val ax = if (h.dx < 0) b.right else b.left
                val ay = if (h.dy < 0) b.bottom else b.top
                val vx = h.dx * b.width
                val vy = h.dy * b.height
                val s = ((vx + dx) * vx + (vy + dy) * vy) / (vx * vx + vy * vy)
                val w = max(b.width * s, minW)
                val hh = w / ratio
                val x2 = ax + h.dx * w
                val y2 = ay + h.dy * hh
                return CropRect(min(ax, x2), min(ay, y2), max(ax, x2), max(ay, y2))
            }
            return if (h.dx != 0) {
                val w = max(b.width + h.dx * dx, minW)
                val hh = w / ratio
                val l = if (h.dx < 0) b.right - w else b.left
                CropRect(l, b.centerY - hh / 2, l + w, b.centerY + hh / 2)
            } else {
                val hh = max(b.height + h.dy * dy, minW / ratio)
                val w = hh * ratio
                val t = if (h.dy < 0) b.bottom - hh else b.top
                CropRect(b.centerX - w / 2, t, b.centerX + w / 2, t + hh)
            }
        }
    }
}

/**
 * The upright image of [size] turned by [tenths] of a degree: tests and fits for crops.
 * Operations fit crops exactly to the edge ([inside]); storing a crop in millionths then moves
 * its edges by up to a millionth of the image, which the final test allows.
 */
internal class Frame(size: ImageSize, tenths: Int, inside: Boolean = true) {
    private val tol = (if (inside) 1e-9 else 4e-6) * max(size.width, size.height)
    private val hw = size.width / 2.0 + tol
    private val hh = size.height / 2.0 + tol
    private val c = cos(tenths / 10.0 * PI / 180)
    private val s = sin(tenths / 10.0 * PI / 180)

    // a point of the turned picture back in the upright image: rotate by -angle
    private fun backX(x: Double, y: Double) = c * x + s * y
    private fun backY(x: Double, y: Double) = -s * x + c * y

    fun fits(r: CropRect): Boolean = listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)
        .all { (x, y) -> abs(backX(x, y)) <= hw && abs(backY(x, y)) <= hh }

    /** Half the width of the largest frame of [ratio] centred at ([cx], [cy]); null if none fits. */
    fun maxHalfWidth(ratio: Double, cx: Double, cy: Double): Double? {
        val bx = backX(cx, cy)
        val by = backY(cx, cy)
        if (abs(bx) > hw || abs(by) > hh) return null
        var best = Double.MAX_VALUE
        for (sx in listOf(-1.0, 1.0)) for (sy in listOf(-1.0, 1.0)) {
            // corner offset (sx a, sy a / ratio) turned back, per unit of a
            val kx = backX(sx, sy / ratio)
            val ky = backY(sx, sy / ratio)
            if (kx > 0) best = min(best, (hw - bx) / kx)
            if (kx < 0) best = min(best, (-hw - bx) / kx)
            if (ky > 0) best = min(best, (hh - by) / ky)
            if (ky < 0) best = min(best, (-hh - by) / ky)
        }
        return max(0.0, best)
    }

    /**
     * The point nearest to ([x], [y]) where a crop of the size of [r] still fits. In the upright
     * image the allowed centres form a rectangle, so the nearest one is a clamp there.
     */
    fun clampCenter(r: CropRect, x: Double, y: Double): Pair<Double, Double> {
        val ox = listOf(-r.width / 2, r.width / 2)
        val oy = listOf(-r.height / 2, r.height / 2)
        val offX = ox.flatMap { a -> oy.map { b -> backX(a, b) } }
        val offY = ox.flatMap { a -> oy.map { b -> backY(a, b) } }
        val loX = -hw - offX.min()
        val hiX = hw - offX.max()
        val loY = -hh - offY.min()
        val hiY = hh - offY.max()
        val bx = if (loX <= hiX) backX(x, y).coerceIn(loX, hiX) else 0.0
        val by = if (loY <= hiY) backY(x, y).coerceIn(loY, hiY) else 0.0
        // forward again: rotate by +angle
        return (c * bx - s * by) to (s * bx + c * by)
    }
}

