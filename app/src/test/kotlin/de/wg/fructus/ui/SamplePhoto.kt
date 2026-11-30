// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/** A synthetic harbour at dusk, 4:3, so screenshots show a photo without shipping one. */
fun samplePhoto(width: Int = 800, height: Int = 600): Bitmap {
    val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val horizon = height * 0.58f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = LinearGradient(0f, 0f, 0f, horizon, 0xFF5B86B8.toInt(), 0xFFF2C48D.toInt(), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, width.toFloat(), horizon, p)
    p.shader = LinearGradient(0f, horizon, 0f, height.toFloat(), 0xFFC79A6A.toInt(), 0xFF2F4A63.toInt(), Shader.TileMode.CLAMP)
    c.drawRect(0f, horizon, width.toFloat(), height.toFloat(), p)
    p.shader = null
    p.color = 0xFF3D4652.toInt()
    var x = 0f
    var seed = 7
    while (x < width) {
        seed = (seed * 9301 + 49297) % 233280
        val w = width / 400f * (14 + seed % 26)
        val h = height / 300f * (18 + seed % 64)
        c.drawRect(x, horizon - h, x + w, horizon, p)
        x += w + width / 200f
    }
    p.color = 0xFF1D2228.toInt()
    c.drawRect(0f, height * 0.88f, width * 0.4f, height.toFloat(), p)
    return b
}
