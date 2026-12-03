// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.camera.core.SurfaceRequest
import androidx.camera.compose.CameraXViewfinder
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import kotlinx.coroutines.delay

/**
 * Full-bleed camera preview with pinch-to-zoom and tap-to-focus. [onViewSize] reports the size in px
 * (the overlay in [overlay] is drawn in exactly this coordinate space).
 */
@Composable
fun ScanViewfinder(
    surfaceRequest: SurfaceRequest?,
    onViewSize: (width: Int, height: Int) -> Unit,
    onPinch: (Float) -> Unit,
    onTapFocus: (x: Float, y: Float) -> Unit,
    modifier: Modifier = Modifier,
    /** Drawn under the camera surface and the overlay; only used by store-screenshot rendering (null in the app). */
    backdrop: (@Composable BoxScope.() -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val onPinchState by rememberUpdatedState(onPinch)
    val onTapState by rememberUpdatedState(onTapFocus)
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    val focusAlpha = remember { Animatable(0f) }
    val focusScale = remember { Animatable(1.4f) }
    val cd = stringResource(R.string.cd_viewfinder)

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            focusAlpha.snapTo(1f)
            focusScale.snapTo(1.4f)
            focusScale.animateTo(1f)
            delay(500)
            focusAlpha.animateTo(0f)
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .semantics { contentDescription = cd }
            .onSizeChanged { onViewSize(it.width, it.height) }
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) onPinchState(zoom) }
            }
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    focusPoint = p
                    onTapState(p.x, p.y)
                }
            },
    ) {
        backdrop?.invoke(this)
        surfaceRequest?.let { key(it) { CameraXViewfinder(surfaceRequest = it, modifier = Modifier.fillMaxSize()) } }
        overlay()
        val fp = focusPoint
        if (fp != null) {
            Canvas(Modifier.fillMaxSize()) {
                val a = focusAlpha.value
                if (a > 0f) {
                    drawCircle(
                        color = Color.White.copy(alpha = a),
                        radius = 36.dp.toPx() * focusScale.value,
                        center = fp,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
    }
}
