// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** When a drag counts as a dismiss: dragged far enough, or flung fast enough in the dismiss direction. */
object SwipeDismissPolicy {
    fun shouldDismiss(
        offsetPx: Float,
        velocityPxPerSec: Float,
        distanceThresholdPx: Float,
        velocityThresholdPxPerSec: Float,
    ): Boolean = offsetPx >= distanceThresholdPx || (offsetPx > 0f && velocityPxPerSec >= velocityThresholdPxPerSec)

    /** 0 (at rest) .. 1 (at the threshold or beyond), used to fade the dock while it is dragged away. */
    fun progress(offsetPx: Float, distanceThresholdPx: Float): Float =
        if (distanceThresholdPx <= 0f) 0f else (offsetPx / (distanceThresholdPx * 2f)).coerceIn(0f, 1f)
}

/**
 * Drag the dock away to dismiss it: down in portrait ([vertical] = true), towards the end edge for the side rail.
 * The content follows the finger and springs back when released early. Inner scrollables keep priority for
 * their own drags, so long scrolling text still scrolls; the ✕ button remains the explicit way to dismiss.
 */
fun Modifier.swipeToDismiss(vertical: Boolean, onDismiss: () -> Unit): Modifier = composed {
    val density = LocalDensity.current
    val distance = with(density) { 72.dp.toPx() }
    val velocity = with(density) { 900.dp.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val onDismissState by rememberUpdatedState(onDismiss)

    val dragState = rememberDraggableState { delta ->
        scope.launch { offset.snapTo((offset.value + delta).coerceAtLeast(0f)) }
    }

    this
        .graphicsLayer { alpha = 1f - 0.5f * SwipeDismissPolicy.progress(offset.value, distance) }
        .offset { if (vertical) IntOffset(0, offset.value.roundToInt()) else IntOffset(offset.value.roundToInt(), 0) }
        .draggable(
            state = dragState,
            orientation = if (vertical) Orientation.Vertical else Orientation.Horizontal,
            onDragStopped = { v ->
                if (SwipeDismissPolicy.shouldDismiss(offset.value, v, distance, velocity)) {
                    onDismissState()
                } else {
                    scope.launch { offset.animateTo(0f, spring(stiffness = 500f)) }
                }
            },
        )
}
