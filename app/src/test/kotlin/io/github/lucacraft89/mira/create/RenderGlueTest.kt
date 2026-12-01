// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.PathCmd
import io.github.lucacraft89.mira.core.qrgen.QrGeometry
import io.github.lucacraft89.mira.core.qrgen.QrGradient
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import io.github.lucacraft89.mira.core.qrgen.Rasterizer
import io.github.lucacraft89.mira.core.qrgen.QrEncoder
import io.github.lucacraft89.mira.core.qrgen.SvgWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Records replayed commands. */
private class RecordingSink : PathSink {
    val cmds = ArrayList<PathCmd>()
    override fun moveTo(x: Float, y: Float) { cmds += PathCmd.MoveTo(x.toDouble(), y.toDouble()) }
    override fun lineTo(x: Float, y: Float) { cmds += PathCmd.LineTo(x.toDouble(), y.toDouble()) }
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        cmds += PathCmd.CubicTo(x1.toDouble(), y1.toDouble(), x2.toDouble(), y2.toDouble(), x.toDouble(), y.toDouble())
    }
    override fun close() { cmds += PathCmd.Close }
}

/** Android-free stand-in for Canvas: flattens the replayed path and answers even-odd hit tests. */
private class FlatteningSink : PathSink {
    private val polys = ArrayList<MutableList<Pair<Double, Double>>>()
    private var cur: MutableList<Pair<Double, Double>>? = null
    private var cx = 0.0
    private var cy = 0.0

    override fun moveTo(x: Float, y: Float) {
        cur = mutableListOf(x.toDouble() to y.toDouble()).also { polys += it }
        cx = x.toDouble(); cy = y.toDouble()
    }
    override fun lineTo(x: Float, y: Float) { cur!!.add(x.toDouble() to y.toDouble()); cx = x.toDouble(); cy = y.toDouble() }
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) {
        val n = 16
        for (i in 1..n) {
            val t = i.toDouble() / n
            val u = 1 - t
            val px = u * u * u * cx + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x
            val py = u * u * u * cy + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y
            cur!!.add(px to py)
        }
        cx = x.toDouble(); cy = y.toDouble()
    }
    override fun close() {}

    /** Even-odd rule: odd number of edge crossings of a horizontal ray. */
    fun contains(px: Double, py: Double): Boolean {
        var crossings = 0
        for (poly in polys) {
            for (i in poly.indices) {
                val (x0, y0) = poly[i]
                val (x1, y1) = poly[(i + 1) % poly.size]
                if ((y0 <= py) != (y1 <= py)) {
                    val x = x0 + (py - y0) * (x1 - x0) / (y1 - y0)
                    if (x > px) crossings++
                }
            }
        }
        return crossings % 2 == 1
    }
}

class RenderGlueTest {
    private fun matrix(style: QrStyle) = QrEncoder.encode("https://example.com/render?x=1", quietZoneModules = style.quietZoneModules, logo = style.logo)

    @Test fun replayAtUnitScaleReproducesSceneCommands() {
        val style = QrStyle(dotShape = DotShape.ROUNDED, eyeFrameShape = EyeFrameShape.CIRCLE, eyeBallShape = EyeBallShape.DIAMOND)
        val scene = QrGeometry.scene(matrix(style), style)
        val sink = RecordingSink()
        PathReplay.replay(scene.foreground, sink)
        assertEquals(scene.foreground.size, sink.cmds.size)
        // identical SVG path data means identical geometry to what SvgWriter emits
        assertEquals(SvgWriter.pathData(scene.foreground), SvgWriter.pathData(sink.cmds))
    }

    @Test fun replayScalesCoordinates() {
        val cmds = listOf(
            PathCmd.MoveTo(1.0, 2.0), PathCmd.LineTo(3.0, 2.0),
            PathCmd.CubicTo(1.0, 1.0, 2.0, 2.0, 3.0, 4.0), PathCmd.Close,
        )
        val sink = RecordingSink()
        PathReplay.replay(cmds, sink, 2.5)
        assertEquals(PathCmd.MoveTo(2.5, 5.0), sink.cmds[0])
        assertEquals(PathCmd.LineTo(7.5, 5.0), sink.cmds[1])
        assertEquals(PathCmd.CubicTo(2.5, 2.5, 5.0, 5.0, 7.5, 10.0), sink.cmds[2])
        assertEquals(PathCmd.Close, sink.cmds[3])
    }

    /** The replayed path, filled even-odd, agrees with the reference rasterizer on (almost) every pixel. */
    private fun assertMatchesRasterizer(style: QrStyle) {
        val m = matrix(style)
        val scene = QrGeometry.scene(m, style)
        val px = m.size * 6
        val scale = px / scene.canvasSize
        val sink = FlatteningSink()
        PathReplay.replay(scene.foreground, sink, scale)
        val ref = Rasterizer.render(m, style, px)
        var mismatches = 0
        for (y in 0 until px) for (x in 0 until px) {
            val refDark = (ref[y * px + x] and 0xFF) < 128 // black on white: blue channel decides
            if (sink.contains(x + 0.5, y + 0.5) != refDark) mismatches++
        }
        val ratio = mismatches.toDouble() / (px * px)
        assertTrue("mismatch ratio $ratio for $style", ratio < 0.005)
    }

    @Test fun evenOddFillMatchesRasterizerSquare() = assertMatchesRasterizer(QrStyle())

    @Test fun evenOddFillMatchesRasterizerRounded() =
        assertMatchesRasterizer(QrStyle(dotShape = DotShape.ROUNDED, eyeFrameShape = EyeFrameShape.ROUNDED, eyeBallShape = EyeBallShape.ROUNDED))

    @Test fun evenOddFillMatchesRasterizerCircleDiamond() =
        assertMatchesRasterizer(QrStyle(dotShape = DotShape.CIRCLE, eyeFrameShape = EyeFrameShape.CIRCLE, eyeBallShape = EyeBallShape.DIAMOND, quietZoneModules = 2))

    @Test fun gradientPlanMatchesSceneGeometry() {
        val style = QrStyle(gradient = QrGradient(GradientKind.LINEAR, 0xFF000000.toInt(), 0xFFFF0000.toInt(), 0f))
        val scene = QrGeometry.scene(matrix(style), style)
        val gg = scene.gradient!!
        val plan = GradientPlan.of(scene, style, 2.0)!!
        assertEquals(GradientKind.LINEAR, plan.kind)
        assertEquals((gg.x1 * 2).toFloat(), plan.x1, 1e-4f)
        assertEquals((gg.x2 * 2).toFloat(), plan.x2, 1e-4f)
        assertEquals(plan.y1, plan.y2, 1e-4f) // 0 degrees: left to right
        assertTrue(plan.x2 > plan.x1)
        assertEquals(0xFF000000.toInt(), plan.startColor)
        assertEquals(0xFFFF0000.toInt(), plan.endColor)
    }

    @Test fun radialGradientPlan() {
        val style = QrStyle(gradient = QrGradient(GradientKind.RADIAL, 1, 2))
        val scene = QrGeometry.scene(matrix(style), style)
        val plan = GradientPlan.of(scene, style, 1.0)!!
        assertEquals(GradientKind.RADIAL, plan.kind)
        assertEquals((scene.canvasSize / 2).toFloat(), plan.x1, 1e-4f)
        assertEquals((scene.canvasSize / 2).toFloat(), plan.radius, 1e-4f)
    }

    @Test fun noGradientNoPlan() {
        val style = QrStyle()
        assertNull(GradientPlan.of(QrGeometry.scene(matrix(style), style), style, 1.0))
    }

    @Test fun logoFitIsAspectFit() {
        val wide = LogoFit.fit(10f, 20f, 40f, 40f, 200, 100)
        assertEquals(10f, wide.x, 1e-4f); assertEquals(40f, wide.w, 1e-4f)
        assertEquals(20f + 10f, wide.y, 1e-4f); assertEquals(20f, wide.h, 1e-4f)
        val tall = LogoFit.fit(0f, 0f, 40f, 40f, 100, 200)
        assertEquals(10f, tall.x, 1e-4f); assertEquals(20f, tall.w, 1e-4f); assertEquals(40f, tall.h, 1e-4f)
        val bad = LogoFit.fit(1f, 2f, 3f, 4f, 0, 0)
        assertEquals(3f, bad.w, 0f)
    }

    @Test fun logoDownscale() {
        assertEquals(500 to 250, LogoFit.downscaled(500, 250, 1024))
        assertEquals(1024 to 512, LogoFit.downscaled(4000, 2000, 1024))
        assertEquals(256 to 1024, LogoFit.downscaled(500, 2000, 1024))
        assertEquals(1 to 1024, LogoFit.downscaled(1, 5000, 1024))
    }

    @Test fun logoBoxAppearsInScene() {
        val style = QrStyle(logo = io.github.lucacraft89.mira.core.qrgen.QrLogo("logo", 0.2f, 0.2f, 0.02f))
        val scene = QrGeometry.scene(matrix(style), style)
        val b = scene.logoBox!!
        assertEquals(scene.canvasSize / 2, b.x + b.w / 2, 1e-9)
        assertEquals(scene.canvasSize / 2, b.y + b.h / 2, 1e-9)
    }
}
