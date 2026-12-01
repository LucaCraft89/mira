// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Software scanline rasterizer over [QrGeometry] scenes (even-odd fill, 4x vertical
 * supersampling with exact horizontal coverage). Intended for tests and the scannability
 * guard; the logo area is left as background (the logo image itself is not drawn).
 */
object Rasterizer {
    private const val SS = 4
    private const val CUBIC_STEPS = 10

    /** Returns row-major non-premultiplied ARGB, [sizePx] x [sizePx]. */
    fun render(matrix: QrMatrix, style: QrStyle, sizePx: Int): IntArray {
        require(sizePx > 0)
        val scene = QrGeometry.scene(matrix, style)
        val scale = sizePx / scene.canvasSize
        val out = IntArray(sizePx * sizePx) { style.background }
        val cov = coverage(scene.foreground, scale, sizePx)

        val gg = scene.gradient
        val g = style.gradient
        for (y in 0 until sizePx) for (x in 0 until sizePx) {
            val c = cov[y * sizePx + x]
            if (c <= 0f) continue
            var src = style.foreground
            if (g != null && gg != null) {
                val ux = (x + 0.5) / scale
                val uy = (y + 0.5) / scale
                val t = if (gg.kind == GradientKind.RADIAL) {
                    hypot(ux - gg.x1, uy - gg.y1) / gg.radius
                } else {
                    val dx = gg.x2 - gg.x1
                    val dy = gg.y2 - gg.y1
                    ((ux - gg.x1) * dx + (uy - gg.y1) * dy) / (dx * dx + dy * dy)
                }
                src = lerp(g.startColor, g.endColor, t.coerceIn(0.0, 1.0))
            }
            val a = (((src ushr 24) and 0xFF) * min(1f, c)).toInt()
            out[y * sizePx + x] = over(a, src, out[y * sizePx + x])
        }
        return out
    }

    private fun lerp(a: Int, b: Int, t: Double): Int {
        fun ch(shift: Int): Int {
            val va = (a ushr shift) and 0xFF
            val vb = (b ushr shift) and 0xFF
            return Math.round(va + (vb - va) * t).toInt()
        }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun over(srcA: Int, src: Int, dst: Int): Int {
        if (srcA >= 255) return (0xFF shl 24) or (src and 0xFFFFFF)
        val da = (dst ushr 24) and 0xFF
        val sa = srcA / 255.0
        val dA = da / 255.0
        val oa = sa + dA * (1 - sa)
        if (oa <= 0.0) return 0
        fun ch(shift: Int): Int {
            val s = (src ushr shift) and 0xFF
            val d = (dst ushr shift) and 0xFF
            return Math.round((s * sa + d * dA * (1 - sa)) / oa).toInt().coerceIn(0, 255)
        }
        return (Math.round(oa * 255).toInt() shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private class FloatBuf {
        var a = FloatArray(8)
        var n = 0
        fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    }

    private fun coverage(cmds: List<PathCmd>, scale: Double, size: Int): FloatArray {
        val rows = size * SS
        val xs = arrayOfNulls<FloatBuf>(rows)

        fun edge(x0: Double, y0: Double, x1: Double, y1: Double) {
            if (y0 == y1) return
            val ya = min(y0, y1) * SS
            val yb = max(y0, y1) * SS
            // sample positions are sy + 0.5 in sub-scanline units
            var sy = max(0, Math.ceil(ya - 0.5).toInt())
            val last = min(rows - 1, Math.ceil(yb - 0.5).toInt() - 1)
            val slope = (x1 - x0) / (y1 - y0)
            while (sy <= last) {
                val y = (sy + 0.5) / SS
                val x = x0 + (y - y0) * slope
                (xs[sy] ?: FloatBuf().also { xs[sy] = it }).add(x.toFloat())
                sy++
            }
        }

        var sx = 0.0; var sy0 = 0.0; var cx = 0.0; var cy = 0.0
        for (c in cmds) when (c) {
            is PathCmd.MoveTo -> { cx = c.x * scale; cy = c.y * scale; sx = cx; sy0 = cy }
            is PathCmd.LineTo -> { val nx = c.x * scale; val ny = c.y * scale; edge(cx, cy, nx, ny); cx = nx; cy = ny }
            is PathCmd.CubicTo -> {
                val x1 = c.x1 * scale; val y1 = c.y1 * scale
                val x2 = c.x2 * scale; val y2 = c.y2 * scale
                val x3 = c.x * scale; val y3 = c.y * scale
                var px = cx; var py = cy
                for (i in 1..CUBIC_STEPS) {
                    val t = i.toDouble() / CUBIC_STEPS
                    val u = 1 - t
                    val nx = u * u * u * cx + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3
                    val ny = u * u * u * cy + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3
                    edge(px, py, nx, ny); px = nx; py = ny
                }
                cx = x3; cy = y3
            }
            PathCmd.Close -> { edge(cx, cy, sx, sy0); cx = sx; cy = sy0 }
        }

        val cov = FloatArray(size * size)
        val w = 1f / SS
        for (s in 0 until rows) {
            val b = xs[s] ?: continue
            java.util.Arrays.sort(b.a, 0, b.n)
            val row = (s / SS) * size
            var i = 0
            while (i + 1 < b.n) {
                val x0 = max(0f, b.a[i]); val x1 = min(size.toFloat(), b.a[i + 1])
                i += 2
                if (x1 <= x0) continue
                val p0 = floor(x0).toInt(); val p1 = min(size - 1, floor(x1).toInt())
                if (p0 == p1) { cov[row + p0] += (x1 - x0) * w; continue }
                cov[row + p0] += (p0 + 1 - x0) * w
                for (p in p0 + 1 until p1) cov[row + p] += w
                cov[row + p1] += (x1 - p1) * w
            }
        }
        return cov
    }
}
