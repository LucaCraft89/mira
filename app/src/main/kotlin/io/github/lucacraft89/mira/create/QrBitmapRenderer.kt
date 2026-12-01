// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.QrScene
import io.github.lucacraft89.mira.core.qrgen.QrStyle

/** Offscreen renderer for PNG export. Uses the same [QrScene] as the SVG writer. */
object QrBitmapRenderer {

    /** [logo] is drawn aspect-fit into the scene's logo box. Throws [OutOfMemoryError] for huge sizes. */
    fun render(scene: QrScene, style: QrStyle, logo: Bitmap?, sizePx: Int): Bitmap {
        require(sizePx > 0) { "sizePx" }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val scale = sizePx / scene.canvasSize

        if ((style.background ushr 24) != 0) canvas.drawColor(style.background)

        val path = Path().apply { fillType = Path.FillType.EVEN_ODD }
        PathReplay.replay(scene.foreground, AndroidPathSink(path), scale)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
        val plan = GradientPlan.of(scene, style, scale)
        if (plan == null) {
            paint.color = style.foreground
        } else {
            paint.shader = when (plan.kind) {
                GradientKind.LINEAR -> LinearGradient(
                    plan.x1, plan.y1, plan.x2, plan.y2, plan.startColor, plan.endColor, Shader.TileMode.CLAMP,
                )
                GradientKind.RADIAL -> RadialGradient(
                    plan.x1, plan.y1, plan.radius, plan.startColor, plan.endColor, Shader.TileMode.CLAMP,
                )
            }
        }
        canvas.drawPath(path, paint)

        val box = scene.logoBox
        if (box != null && logo != null) {
            val p = LogoFit.fit(
                (box.x * scale).toFloat(), (box.y * scale).toFloat(),
                (box.w * scale).toFloat(), (box.h * scale).toFloat(), logo.width, logo.height,
            )
            val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(logo, null, RectF(p.x, p.y, p.x + p.w, p.y + p.h), logoPaint)
        }
        return bmp
    }

    private class AndroidPathSink(private val path: Path) : PathSink {
        override fun moveTo(x: Float, y: Float) = path.moveTo(x, y)
        override fun lineTo(x: Float, y: Float) = path.lineTo(x, y)
        override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = path.cubicTo(x1, y1, x2, y2, x, y)
        override fun close() = path.close()
    }
}
