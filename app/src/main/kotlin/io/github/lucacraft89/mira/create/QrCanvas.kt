// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.QrScene
import io.github.lucacraft89.mira.core.qrgen.QrStyle

/** Foreground path of [scene] in module units, EVEN_ODD filled. */
fun QrScene.toComposePath(): Path {
    val p = Path().apply { fillType = PathFillType.EvenOdd }
    PathReplay.replay(
        foreground,
        object : PathSink {
            override fun moveTo(x: Float, y: Float) = p.moveTo(x, y)
            override fun lineTo(x: Float, y: Float) = p.lineTo(x, y)
            override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = p.cubicTo(x1, y1, x2, y2, x, y)
            override fun close() = p.close()
        },
    )
    return p
}

/**
 * Draws the code into a square of side `size.minDimension` at the origin: background, then the
 * foreground path (even-odd, optional gradient), then the logo into [QrScene.logoBox].
 */
fun DrawScope.drawQr(scene: QrScene, style: QrStyle, path: Path, logo: ImageBitmap?) {
    val side = size.minDimension
    val k = (side / scene.canvasSize).toFloat()
    withTransform({ scale(k, k, pivot = Offset.Zero) }) {
        val canvasSide = scene.canvasSize.toFloat()
        if ((style.background ushr 24) != 0) {
            drawRect(Color(style.background), size = Size(canvasSide, canvasSide))
        }
        val plan = GradientPlan.of(scene, style, 1.0)
        val brush: Brush = if (plan == null) {
            SolidColor(Color(style.foreground))
        } else when (plan.kind) {
            GradientKind.LINEAR -> Brush.linearGradient(
                colors = listOf(Color(plan.startColor), Color(plan.endColor)),
                start = Offset(plan.x1, plan.y1),
                end = Offset(plan.x2, plan.y2),
            )
            GradientKind.RADIAL -> Brush.radialGradient(
                colors = listOf(Color(plan.startColor), Color(plan.endColor)),
                center = Offset(plan.x1, plan.y1),
                radius = plan.radius,
            )
        }
        drawPath(path, brush)
    }
    val box = scene.logoBox
    if (box != null && logo != null) {
        // Pixel space, so the integer destination rect is accurate.
        val p = LogoFit.fit(
            (box.x * k).toFloat(), (box.y * k).toFloat(), (box.w * k).toFloat(), (box.h * k).toFloat(),
            logo.width, logo.height,
        )
        drawImage(
            image = logo,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(logo.width, logo.height),
            dstOffset = IntOffset(Math.round(p.x), Math.round(p.y)),
            dstSize = IntSize(Math.round(p.w), Math.round(p.h)),
            filterQuality = FilterQuality.High,
        )
    }
}

/** A square QR view. */
@Composable
fun QrView(
    scene: QrScene,
    style: QrStyle,
    logo: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    val path = remember(scene) { scene.toComposePath() }
    Canvas(modifier) { drawQr(scene, style, path, logo) }
}
