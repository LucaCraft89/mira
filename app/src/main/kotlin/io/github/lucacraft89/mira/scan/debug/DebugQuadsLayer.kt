// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan.debug

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lucacraft89.mira.core.scanner.debug.DebugQuads
import io.github.lucacraft89.mira.core.scanner.tracker.Point

private val RawColor = Color(0xFFFF3B30)
private val ReckonedColor = Color(0xFFFFD60A)

/** Raw (last decode, red) and reckoned (after motion tracking, yellow) quads in viewfinder px. No touch handling. */
@Composable
fun DebugQuadsLayer(quads: DebugQuads, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 1.dp.toPx())
            quads.raw.forEach { q -> drawQuad(q, RawColor, stroke, "raw") }
            quads.reckoned.forEach { q -> drawQuad(q, ReckonedColor, stroke, null) }
        }
        Row(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 96.dp)
                .background(Color(0x99000000))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendItem(RawColor, "last decode")
            LegendItem(ReckonedColor, "motion tracked")
            LegendItem(MaterialTheme.colorScheme.primary, "displayed")
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color))
        Text(label, color = Color.White, fontSize = 9.sp, lineHeight = 10.sp)
    }
}

private fun DrawScope.drawQuad(points: List<Point>, color: Color, stroke: Stroke, tag: String?) {
    if (points.size < 3) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        close()
    }
    drawPath(path, color, style = stroke)
    if (tag != null) {
        val paint = android.graphics.Paint().apply {
            this.color = color.toArgb()
            textSize = 10.dp.toPx()
            isAntiAlias = true
        }
        val x = points[0].x + 3.dp.toPx()
        val y = points[0].y - 3.dp.toPx()
        drawIntoCanvas { it.nativeCanvas.drawText(tag, x, y, paint) }
    }
}
