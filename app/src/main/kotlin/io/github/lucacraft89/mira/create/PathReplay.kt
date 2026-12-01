// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.PathCmd
import io.github.lucacraft89.mira.core.qrgen.QrScene
import io.github.lucacraft89.mira.core.qrgen.QrStyle

/** Platform-neutral path builder; adapters wrap Compose and android.graphics paths. */
interface PathSink {
    fun moveTo(x: Float, y: Float)
    fun lineTo(x: Float, y: Float)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float)
    fun close()
}

/** Feeds the scene's [PathCmd] list into a [PathSink], scaling module units by [scale]. */
object PathReplay {
    fun replay(cmds: List<PathCmd>, sink: PathSink, scale: Double = 1.0) {
        for (c in cmds) when (c) {
            is PathCmd.MoveTo -> sink.moveTo((c.x * scale).toFloat(), (c.y * scale).toFloat())
            is PathCmd.LineTo -> sink.lineTo((c.x * scale).toFloat(), (c.y * scale).toFloat())
            is PathCmd.CubicTo -> sink.cubicTo(
                (c.x1 * scale).toFloat(), (c.y1 * scale).toFloat(),
                (c.x2 * scale).toFloat(), (c.y2 * scale).toFloat(),
                (c.x * scale).toFloat(), (c.y * scale).toFloat(),
            )
            PathCmd.Close -> sink.close()
        }
    }
}

/** Gradient in device units, derived from [QrScene.gradient] exactly as [io.github.lucacraft89.mira.core.qrgen.SvgWriter] does. */
data class GradientPlan(
    val kind: GradientKind,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    /** Radial only. */
    val radius: Float,
    val startColor: Int,
    val endColor: Int,
) {
    companion object {
        fun of(scene: QrScene, style: QrStyle, scale: Double): GradientPlan? {
            val g = style.gradient ?: return null
            val gg = scene.gradient ?: return null
            return GradientPlan(
                kind = gg.kind,
                x1 = (gg.x1 * scale).toFloat(), y1 = (gg.y1 * scale).toFloat(),
                x2 = (gg.x2 * scale).toFloat(), y2 = (gg.y2 * scale).toFloat(),
                radius = (gg.radius * scale).toFloat(),
                startColor = g.startColor, endColor = g.endColor,
            )
        }
    }
}

/** Aspect-fit placement of an image in a box (SVG `xMidYMid meet`). */
object LogoFit {
    data class Placement(val x: Float, val y: Float, val w: Float, val h: Float)

    fun fit(boxX: Float, boxY: Float, boxW: Float, boxH: Float, imgW: Int, imgH: Int): Placement {
        if (imgW <= 0 || imgH <= 0) return Placement(boxX, boxY, boxW, boxH)
        val s = minOf(boxW / imgW, boxH / imgH)
        val w = imgW * s
        val h = imgH * s
        return Placement(boxX + (boxW - w) / 2f, boxY + (boxH - h) / 2f, w, h)
    }

    /** Longest side <= [max], aspect preserved, never upscaled. */
    fun downscaled(w: Int, h: Int, max: Int): Pair<Int, Int> {
        val longest = maxOf(w, h)
        if (longest <= max || longest <= 0) return w to h
        val f = max.toFloat() / longest
        return maxOf(1, Math.round(w * f)) to maxOf(1, Math.round(h * f))
    }
}
