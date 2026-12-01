// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Path command in canvas module units (1.0 = one module, quiet zone included). */
sealed interface PathCmd {
    data class MoveTo(val x: Double, val y: Double) : PathCmd
    data class LineTo(val x: Double, val y: Double) : PathCmd
    data class CubicTo(
        val x1: Double, val y1: Double,
        val x2: Double, val y2: Double,
        val x: Double, val y: Double,
    ) : PathCmd
    data object Close : PathCmd
}

data class RectD(val x: Double, val y: Double, val w: Double, val h: Double) {
    fun intersects(o: RectD, eps: Double = 1e-6): Boolean =
        x + eps < o.x + o.w && o.x + eps < x + w && y + eps < o.y + o.h && o.y + eps < y + h
}

/** Gradient line in canvas units; for radial, (x1,y1) is the centre and [radius] the radius. */
data class GradientGeometry(
    val kind: GradientKind,
    val x1: Double, val y1: Double,
    val x2: Double, val y2: Double,
    val radius: Double,
)

/**
 * Everything a renderer needs. Fill [foreground] with the style's colour/gradient using the
 * EVEN-ODD fill rule (Android: Path.FillType.EVEN_ODD); paint [canvasSize] square with the
 * background first. [logoBox] is where the caller draws the logo image; modules under the
 * padded area have already been removed from [foreground].
 */
class QrScene(
    val canvasSize: Double,
    val foreground: List<PathCmd>,
    val logoBox: RectD?,
    val logoCovered: RectD?,
    val gradient: GradientGeometry?,
)

/** Shared geometry consumed by the SVG writer, the test rasterizer and the Canvas renderer. */
object QrGeometry {
    private const val K = 0.5522847498307936

    private const val ROUNDED_DOT_RADIUS = 0.35
    private const val CIRCLE_DOT_RADIUS = 0.45

    fun scene(matrix: QrMatrix, style: QrStyle): QrScene {
        val q = matrix.quietZone.toDouble()
        val n = matrix.moduleCount
        val size = matrix.size.toDouble()
        val covered = style.logo?.let { logoCoveredRect(matrix, it) }
        val cmds = ArrayList<PathCmd>()

        fun visible(x: Int, y: Int) =
            matrix.isDark(x, y) && !matrix.isFinderModule(x, y) &&
                (covered == null || !moduleRect(matrix, x, y).intersects(covered))

        for (y in 0 until n) {
            var x = 0
            while (x < n) {
                if (!visible(x, y)) { x++; continue }
                if (style.dotShape == DotShape.SQUARE) {
                    var e = x
                    while (e < n && visible(e, y)) e++
                    cmds.rect(q + x, q + y, (e - x).toDouble(), 1.0)
                    x = e
                } else {
                    val dx = q + x
                    val dy = q + y
                    when (style.dotShape) {
                        DotShape.ROUNDED -> cmds.roundRect(dx, dy, 1.0, 1.0, ROUNDED_DOT_RADIUS)
                        DotShape.CIRCLE -> cmds.ellipse(dx + 0.5, dy + 0.5, CIRCLE_DOT_RADIUS, CIRCLE_DOT_RADIUS)
                        DotShape.DIAMOND -> cmds.diamond(dx, dy, 1.0, 1.0)
                        DotShape.SQUARE -> {}
                    }
                    x++
                }
            }
        }

        for (f in matrix.finderRegions) {
            val ex = q + f.x
            val ey = q + f.y
            // frame: outer 7x7, inner 5x5 hole (even-odd makes the ring)
            when (style.eyeFrameShape) {
                EyeFrameShape.SQUARE -> { cmds.rect(ex, ey, 7.0, 7.0); cmds.rect(ex + 1, ey + 1, 5.0, 5.0) }
                EyeFrameShape.ROUNDED -> {
                    cmds.roundRect(ex, ey, 7.0, 7.0, 2.0); cmds.roundRect(ex + 1, ey + 1, 5.0, 5.0, 1.0)
                }
                EyeFrameShape.CIRCLE -> {
                    cmds.ellipse(ex + 3.5, ey + 3.5, 3.5, 3.5); cmds.ellipse(ex + 3.5, ey + 3.5, 2.5, 2.5)
                }
            }
            val bx = ex + 2
            val by = ey + 2
            when (style.eyeBallShape) {
                EyeBallShape.SQUARE -> cmds.rect(bx, by, 3.0, 3.0)
                EyeBallShape.ROUNDED -> cmds.roundRect(bx, by, 3.0, 3.0, 0.9)
                EyeBallShape.CIRCLE -> cmds.ellipse(bx + 1.5, by + 1.5, 1.5, 1.5)
                EyeBallShape.DIAMOND -> cmds.diamond(bx - 0.25, by - 0.25, 3.5, 3.5) // slightly enlarged: a plain 3x3 diamond is too small to detect
            }
        }

        return QrScene(size, cmds, style.logo?.let { logoBoxRect(matrix, it) }, covered, style.gradient?.let { gradientGeometry(size, it) })
    }

    private fun moduleRect(m: QrMatrix, x: Int, y: Int) = RectD(m.quietZone + x.toDouble(), m.quietZone + y.toDouble(), 1.0, 1.0)

    /** Where the logo image itself is drawn (canvas units). */
    fun logoBoxRect(m: QrMatrix, logo: QrLogo): RectD {
        val n = m.moduleCount.toDouble()
        val w = logo.widthFraction * n
        val h = logo.heightFraction * n
        return RectD((m.size - w) / 2, (m.size - h) / 2, w, h)
    }

    /** Logo box plus padding; modules touching this rect are removed. */
    fun logoCoveredRect(m: QrMatrix, logo: QrLogo): RectD {
        val n = m.moduleCount.toDouble()
        val w = (logo.widthFraction + 2 * logo.paddingFraction) * n
        val h = (logo.heightFraction + 2 * logo.paddingFraction) * n
        return RectD((m.size - w) / 2, (m.size - h) / 2, w, h)
    }

    /** Number of whole modules (dark or light) removed for the logo. */
    fun coveredModuleCount(m: QrMatrix, logo: QrLogo): Int {
        val r = logoCoveredRect(m, logo)
        var c = 0
        for (y in 0 until m.moduleCount) for (x in 0 until m.moduleCount) if (moduleRect(m, x, y).intersects(r)) c++
        return c
    }

    fun logoOverlapsFinder(m: QrMatrix, logo: QrLogo): Boolean {
        val r = logoCoveredRect(m, logo)
        return m.finderRegions.any {
            RectD(m.quietZone + it.x.toDouble(), m.quietZone + it.y.toDouble(), 7.0, 7.0).intersects(r)
        }
    }

    fun gradientGeometry(size: Double, g: QrGradient): GradientGeometry {
        val c = size / 2
        return if (g.kind == GradientKind.RADIAL) {
            GradientGeometry(g.kind, c, c, c, c, c)
        } else {
            val a = Math.toRadians(g.angleDegrees.toDouble())
            val dx = cos(a)
            val dy = sin(a)
            val half = size * (abs(dx) + abs(dy)) / 2
            GradientGeometry(g.kind, c - dx * half, c - dy * half, c + dx * half, c + dy * half, 0.0)
        }
    }

    // ---- primitive shapes ----

    private fun MutableList<PathCmd>.rect(x: Double, y: Double, w: Double, h: Double) {
        add(PathCmd.MoveTo(x, y)); add(PathCmd.LineTo(x + w, y))
        add(PathCmd.LineTo(x + w, y + h)); add(PathCmd.LineTo(x, y + h)); add(PathCmd.Close)
    }

    private fun MutableList<PathCmd>.diamond(x: Double, y: Double, w: Double, h: Double) {
        add(PathCmd.MoveTo(x + w / 2, y)); add(PathCmd.LineTo(x + w, y + h / 2))
        add(PathCmd.LineTo(x + w / 2, y + h)); add(PathCmd.LineTo(x, y + h / 2)); add(PathCmd.Close)
    }

    private fun MutableList<PathCmd>.roundRect(x: Double, y: Double, w: Double, h: Double, radius: Double) {
        val r = min(radius, min(w, h) / 2)
        val k = r * (1 - K)
        add(PathCmd.MoveTo(x + r, y))
        add(PathCmd.LineTo(x + w - r, y))
        add(PathCmd.CubicTo(x + w - k, y, x + w, y + k, x + w, y + r))
        add(PathCmd.LineTo(x + w, y + h - r))
        add(PathCmd.CubicTo(x + w, y + h - k, x + w - k, y + h, x + w - r, y + h))
        add(PathCmd.LineTo(x + r, y + h))
        add(PathCmd.CubicTo(x + k, y + h, x, y + h - k, x, y + h - r))
        add(PathCmd.LineTo(x, y + r))
        add(PathCmd.CubicTo(x, y + k, x + k, y, x + r, y))
        add(PathCmd.Close)
    }

    private fun MutableList<PathCmd>.ellipse(cx: Double, cy: Double, rx: Double, ry: Double) {
        add(PathCmd.MoveTo(cx + rx, cy))
        add(PathCmd.CubicTo(cx + rx, cy + ry * K, cx + rx * K, cy + ry, cx, cy + ry))
        add(PathCmd.CubicTo(cx - rx * K, cy + ry, cx - rx, cy + ry * K, cx - rx, cy))
        add(PathCmd.CubicTo(cx - rx, cy - ry * K, cx - rx * K, cy - ry, cx, cy - ry))
        add(PathCmd.CubicTo(cx + rx * K, cy - ry, cx + rx, cy - ry * K, cx + rx, cy))
        add(PathCmd.Close)
    }
}
