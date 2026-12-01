// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon

/** Expressive shape per content type; the badge morphs between them when the dock content swaps. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun badgeShape(type: TypeLabel): RoundedPolygon = when (type) {
    TypeLabel.LINK -> MaterialShapes.Cookie9Sided
    TypeLabel.WIFI -> MaterialShapes.Sunny
    TypeLabel.CONTACT -> MaterialShapes.Clover4Leaf
    TypeLabel.CALENDAR -> MaterialShapes.Square
    TypeLabel.PHONE -> MaterialShapes.Pill
    TypeLabel.SMS -> MaterialShapes.Flower
    TypeLabel.EMAIL -> MaterialShapes.Diamond
    TypeLabel.GEO -> MaterialShapes.Heart
    TypeLabel.PAYMENT -> MaterialShapes.Gem
    TypeLabel.OTP -> MaterialShapes.SoftBurst
    TypeLabel.PASSKEY -> MaterialShapes.Burst
    TypeLabel.TEXT -> MaterialShapes.Oval
    TypeLabel.BARCODE -> MaterialShapes.Slanted
}.normalized()

/** Path of [morph] at [progress] scaled to [size]. */
internal fun morphPath(morph: Morph, progress: Float, size: Size): Path {
    val path = Path()
    val cubics = morph.asCubics(progress)
    if (cubics.isEmpty()) return path
    path.moveTo(cubics.first().anchor0X * size.width, cubics.first().anchor0Y * size.height)
    for (c in cubics) {
        path.cubicTo(
            c.control0X * size.width, c.control0Y * size.height,
            c.control1X * size.width, c.control1Y * size.height,
            c.anchor1X * size.width, c.anchor1Y * size.height,
        )
    }
    path.close()
    return path
}

/** A type icon on a shape that morphs when [type] changes. */
@Composable
fun MorphBadge(type: TypeLabel, modifier: Modifier = Modifier, size: Dp = 48.dp, warn: Boolean = false) {
    var from by remember { mutableStateOf(type) }
    var to by remember { mutableStateOf(type) }
    val progress = remember { Animatable(1f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(type) {
        if (type != to) {
            from = to
            to = type
            progress.snapTo(0f)
            progress.animateTo(1f, spec)
        }
    }
    val morph = remember(from, to) { Morph(badgeShape(from), badgeShape(to)) }
    val container = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val content = if (warn) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Box(
        modifier
            .size(size)
            .drawBehind { drawPath(morphPath(morph, progress.value, this.size), container) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(ScanIcons.forType(type), contentDescription = null, tint = content, modifier = Modifier.size(size / 2))
    }
}
