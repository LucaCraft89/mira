// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import io.github.lucacraft89.mira.core.scanner.OverlayStyle
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.hypot
import kotlin.math.min

/** One outline to draw, corners already in preview *buffer* pixels. */
class FrameOutline(val corners: List<Point>, val docked: Boolean)

/**
 * Draws code outlines into the overlay canvas of a preview frame. Used on the effect's handler thread only
 * (the paints are not thread safe). Widths are given in screen dp and scaled to buffer pixels.
 */
class FrameOutlineRenderer {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()

    fun clear(canvas: Canvas) = canvas.drawColor(0, PorterDuff.Mode.CLEAR)

    fun draw(canvas: Canvas, outlines: List<FrameOutline>, style: OverlayStyle, bufferPerScreenPx: Float, dockedOverride: Int? = null) {
        val unit = style.density * bufferPerScreenPx // buffer px per dp
        val radius = 14f * unit
        for (o in outlines) {
            roundedPolygon(path, o.corners, radius)
            if (o.docked) {
                val color = dockedOverride ?: style.dockedColor
                fill.color = withAlpha(color, 0.14f)
                canvas.drawPath(path, fill)
                glow.color = withAlpha(color, 0.25f)
                glow.strokeWidth = 4f * unit * 2.6f
                canvas.drawPath(path, glow)
                stroke.color = color
                stroke.strokeWidth = 4f * unit
            } else {
                stroke.color = style.otherColor
                stroke.strokeWidth = 2.5f * unit
            }
            canvas.drawPath(path, stroke)
        }
    }

    private fun withAlpha(argb: Int, alpha: Float): Int {
        val a = (((argb ushr 24) and 0xFF) * alpha).toInt().coerceIn(0, 255)
        return (a shl 24) or (argb and 0x00FFFFFF)
    }

    /** Closed polygon with each vertex rounded by up to [radius] (clamped to half an edge). */
    private fun roundedPolygon(out: Path, corners: List<Point>, radius: Float) {
        out.reset()
        val n = corners.size
        if (n < 3) return
        for (i in 0 until n) {
            val prev = corners[(i + n - 1) % n]
            val cur = corners[i]
            val next = corners[(i + 1) % n]
            val inLen = hypot(cur.x - prev.x, cur.y - prev.y)
            val outLen = hypot(next.x - cur.x, next.y - cur.y)
            val r = min(radius, min(inLen, outLen) / 2f)
            val ax = if (inLen > 0f) cur.x + (prev.x - cur.x) / inLen * r else cur.x
            val ay = if (inLen > 0f) cur.y + (prev.y - cur.y) / inLen * r else cur.y
            val bx = if (outLen > 0f) cur.x + (next.x - cur.x) / outLen * r else cur.x
            val by = if (outLen > 0f) cur.y + (next.y - cur.y) / outLen * r else cur.y
            if (i == 0) out.moveTo(ax, ay) else out.lineTo(ax, ay)
            out.quadTo(cur.x, cur.y, bx, by)
        }
        out.close()
    }
}
