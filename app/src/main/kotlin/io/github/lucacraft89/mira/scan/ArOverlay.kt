// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.core.parser.JvmSpoofDetector
import io.github.lucacraft89.mira.core.scanner.debug.MotionHint
import io.github.lucacraft89.mira.core.scanner.motion.Prediction
import io.github.lucacraft89.mira.core.scanner.tracker.CornerSmoother
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

private class LastOverlays(var items: List<OverlayItem>)

/**
 * Draws every tracked code on top of the viewfinder. Coordinates are viewfinder pixels, so this must be
 * laid out with exactly the viewfinder's size. In the Lost phase the last outlines fade out.
 */
@Composable
fun ArOverlay(
    overlays: List<OverlayItem>,
    phase: OverlayPhase,
    onLabelTapped: (String) -> Unit,
    modifier: Modifier = Modifier,
    topInsetPx: Float = 0f,
    showCrosshair: Boolean = true,
    /** Camera velocity at the time the quads were valid; extrapolated to display time when [prediction] is on. */
    motion: MotionHint = MotionHint.NONE,
    prediction: Boolean = false,
    leadMs: Int = 0,
    smootherOmega: Float = SMOOTHER_OMEGA,
    /** Gyro-based prediction (when the controller trusts it) to the displayed frame's time. */
    inertial: Boolean = false,
    displayLatencyMs: Int = 60,
    /** False when the outline is drawn inside the camera frame instead (labels and the crosshair stay here). */
    drawOutline: Boolean = true,
) {
    val holder = remember { LastOverlays(emptyList()) }
    if (overlays.isNotEmpty()) holder.items = overlays
    val lost = phase == OverlayPhase.Lost
    val shown = when {
        overlays.isNotEmpty() -> overlays
        lost -> holder.items
        else -> emptyList()
    }
    if (phase == OverlayPhase.Idle || phase == OverlayPhase.Dismissed) holder.items = emptyList()
    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    Box(modifier.fillMaxSize().onSizeChanged { boxSize = it }) {
        // With several codes in view, a crosshair at the centre shows what the dock will pick. It lights up
        // when a code is under it (the tracker gives such a code the dock immediately).
        Crosshair(
            visible = showCrosshair && overlays.size > 1,
            locked = overlays.any { it.isDocked && pointInQuad(it.corners, boxSize.width / 2f, boxSize.height / 2f) },
        )
        for (item in shown) {
            key(item.id) { ArCode(item, visible = !lost, onLabelTapped, topInsetPx, motion, prediction, leadMs, smootherOmega, inertial, displayLatencyMs, drawOutline) }
        }
    }
}

@Composable
private fun ArCode(
    item: OverlayItem,
    visible: Boolean,
    onLabelTapped: (String) -> Unit,
    topInsetPx: Float,
    motion: MotionHint,
    prediction: Boolean,
    leadMs: Int,
    omega: Float,
    inertial: Boolean,
    displayLatencyMs: Int,
    drawOutline: Boolean,
) {
    val target by rememberUpdatedState(item.corners)
    val motionNow by rememberUpdatedState(motion)
    val predictionNow by rememberUpdatedState(prediction)
    val leadNow by rememberUpdatedState(leadMs)
    val inertialNow by rememberUpdatedState(inertial)
    val displayLatencyNow by rememberUpdatedState(displayLatencyMs)
    // Positions now arrive every camera frame (motion tracking), so keep the spring stiff: just enough to hide jitter.
    val smoother = remember(omega) { CornerSmoother(omega = omega) }
    var corners by remember { mutableStateOf(item.corners) }

    // Every display frame: take the latest measured corners, extrapolate them to *now* using the camera velocity
    // (frame age + lead), then spring-smooth. Running at vsync rate also makes motion smoother than the 30 Hz
    // camera updates. Cheap: 4 points per code.
    LaunchedEffect(smoother) {
        var last = withFrameNanosCompat()
        while (true) {
            val frameNs = withFrameNanosCompat()
            val dt = ((frameNs - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
            last = frameNs
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val hint = motionNow
            // Preferred: rotate the quad with the gyro from the frame's capture time to the time of the frame the
            // user is looking at (now minus the preview's own delay). Fallback: constant-velocity extrapolation.
            val inertialQuad = if (inertialNow) hint.predictor?.predict(target, hint.validAtMs, nowMs - displayLatencyNow) else null
            val aimed = inertialQuad ?: run {
                val (dx, dy) = Prediction.shift(hint, nowMs, leadNow, predictionNow)
                Prediction.apply(target, dx, dy)
            }
            corners = smoother.update(aimed, dt)
        }
    }

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val alpha by animateFloatAsState(if (visible && entered) 1f else 0f, tween(if (visible) 160 else 280), label = "ar-alpha")
    val stroke by animateDpAsState(if (item.isDocked) 4.dp else 2.5.dp, label = "ar-stroke")

    val primary = MaterialTheme.colorScheme.primary
    val secondary = Color.White.copy(alpha = 0.85f)
    val outline = if (item.isDocked) primary else secondary
    val density = LocalDensity.current
    val strokePx = with(density) { stroke.toPx() }
    val radiusPx = with(density) { 14.dp.toPx() }

    if (drawOutline) Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        val path = roundedPolygonPath(corners, radiusPx)
        if (item.isDocked) {
            drawPath(path, outline.copy(alpha = 0.14f), style = Fill)
            drawPath(path, outline.copy(alpha = 0.25f), style = Stroke(strokePx * 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawPath(path, outline, style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    val label = remember(item.text, item.format) { DockModels.overlayLabel(item.text, item.format, JvmSpoofDetector) }
    val labelText = when (label) {
        is OverlayLabel.Domain -> label.text
        is OverlayLabel.Type -> stringResource(label.label.stringRes())
    }
    val warn = (label as? OverlayLabel.Domain)?.warn == true
    val gapPx = with(density) { 10.dp.toPx() }
    val a11y = stringResource(io.github.lucacraft89.mira.R.string.cd_label_open, labelText)

    Layout(
        content = {
            Box(Modifier.graphicsLayer { this.alpha = alpha }) {
                ArLabel(
                    text = labelText,
                    warn = warn,
                    docked = item.isDocked,
                    type = (label as? OverlayLabel.Type)?.label,
                    enabled = alpha > 0.5f,
                    onClick = { onLabelTapped(item.id) },
                    modifier = Modifier.semantics { contentDescription = a11y },
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val p = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val (x, y) = labelTopLeft(
                corners = corners,
                labelWidth = p.width.toFloat(),
                labelHeight = p.height.toFloat(),
                containerWidth = constraints.maxWidth.toFloat(),
                containerHeight = constraints.maxHeight.toFloat(),
                gap = gapPx,
                topInset = topInsetPx,
            )
            p.place(x.toInt(), y.toInt())
        }
    }
}

@Composable
private fun ArLabel(
    text: String,
    warn: Boolean,
    docked: Boolean,
    type: TypeLabel?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val container = when {
        warn -> colors.errorContainer
        docked -> colors.primaryContainer
        else -> colors.surfaceContainerHighest.copy(alpha = 0.92f)
    }
    val content = when {
        warn -> colors.onErrorContainer
        docked -> colors.onPrimaryContainer
        else -> colors.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = container,
        contentColor = content,
        shadowElevation = 3.dp,
        modifier = modifier.minimumInteractiveComponentSize(),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            if (warn) {
                Icon(ScanIcons.Warning, contentDescription = null, modifier = Modifier.size(16.dp).padding(end = 0.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            } else if (type != null) {
                Icon(ScanIcons.forType(type), contentDescription = null, modifier = Modifier.size(16.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
        }
    }
}

private const val SMOOTHER_OMEGA = 45f

/** Viewfinder-centre crosshair. [locked] = a code is currently under it. */
@Composable
private fun Crosshair(visible: Boolean, locked: Boolean) {
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(180), label = "crosshair-alpha")
    val scale by animateFloatAsState(if (locked) 0.78f else 1f, tween(160), label = "crosshair-scale")
    if (alpha <= 0.01f) return
    val color = if (locked) MaterialTheme.colorScheme.primary else Color.White
    val density = LocalDensity.current
    val arm = with(density) { 14.dp.toPx() }
    val gap = with(density) { 6.dp.toPx() }
    val stroke = with(density) { 2.5.dp.toPx() }
    Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val g = gap * scale
        val a = arm * scale
        fun ticks(col: Color, w: Float) {
            drawLine(col, Offset(c.x - g - a, c.y), Offset(c.x - g, c.y), w, StrokeCap.Round)
            drawLine(col, Offset(c.x + g, c.y), Offset(c.x + g + a, c.y), w, StrokeCap.Round)
            drawLine(col, Offset(c.x, c.y - g - a), Offset(c.x, c.y - g), w, StrokeCap.Round)
            drawLine(col, Offset(c.x, c.y + g), Offset(c.x, c.y + g + a), w, StrokeCap.Round)
        }
        ticks(Color.Black.copy(alpha = 0.35f), stroke * 2.2f) // halo keeps it visible on any background
        ticks(color, stroke)
        drawCircle(color, radius = stroke * 0.9f, center = c)
    }
}

private suspend fun withFrameNanosCompat(): Long = androidx.compose.runtime.withFrameNanos { it }

/** Ray-casting point-in-polygon, shared with tests. */
internal fun pointInQuad(c: List<Point>, px: Float, py: Float): Boolean {
    var inside = false
    var j = c.size - 1
    for (i in c.indices) {
        val xi = c[i].x; val yi = c[i].y
        val xj = c[j].x; val yj = c[j].y
        if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) inside = !inside
        j = i
    }
    return inside
}

/** Closed polygon through [corners] with each vertex rounded by up to [radius] px (clamped to half an edge). */
internal fun roundedPolygonPath(corners: List<Point>, radius: Float): Path {
    val path = Path()
    val n = corners.size
    if (n < 3) return path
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
        if (i == 0) path.moveTo(ax, ay) else path.lineTo(ax, ay)
        path.quadraticTo(cur.x, cur.y, bx, by)
    }
    path.close()
    return path
}
