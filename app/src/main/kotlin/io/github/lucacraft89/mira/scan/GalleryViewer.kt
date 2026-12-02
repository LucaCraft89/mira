// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import io.github.lucacraft89.mira.core.scanner.tracker.Point

/** Where a [width] x [height] image lands when fitted (centred, aspect preserved) into a box. */
internal data class FitRect(val scale: Float, val offsetX: Float, val offsetY: Float) {
    fun map(p: Point) = Point(p.x * scale + offsetX, p.y * scale + offsetY)

    companion object {
        fun of(boxWidth: Int, boxHeight: Int, imageWidth: Int, imageHeight: Int): FitRect {
            if (boxWidth <= 0 || boxHeight <= 0 || imageWidth <= 0 || imageHeight <= 0) return FitRect(1f, 0f, 0f)
            val scale = minOf(boxWidth / imageWidth.toFloat(), boxHeight / imageHeight.toFloat())
            return FitRect(scale, (boxWidth - imageWidth * scale) / 2f, (boxHeight - imageHeight * scale) / 2f)
        }
    }
}

/**
 * A picked image shown instead of the camera, with the same AR highlighting and label-tap selection as the live
 * view, plus tapping the code itself. The docked (selected) code is emphasised; the camera is not running.
 */
@Composable
fun GalleryViewer(
    image: GalleryImageUi,
    onSelect: (String) -> Unit,
    topInsetPx: Float,
    modifier: Modifier = Modifier,
) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    val fit = remember(box, image.width, image.height) { FitRect.of(box.width, box.height, image.width, image.height) }
    val mapped: List<OverlayItem> = remember(image.overlays, fit) {
        image.overlays.map { it.copy(corners = it.corners.map(fit::map)) }
    }
    val bitmap = remember(image.bitmap) { image.bitmap.asImageBitmap() }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(mapped) {
                detectTapGestures { tap ->
                    // Topmost (last drawn) code under the finger wins.
                    mapped.lastOrNull { pointInQuad(it.corners, tap.x, tap.y) }?.let { onSelect(it.id) }
                }
            },
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = androidx.compose.ui.res.pluralStringResource(
                io.github.lucacraft89.mira.R.plurals.cd_gallery_image, mapped.size, mapped.size,
            ),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        ArOverlay(
            overlays = mapped,
            phase = if (mapped.size > 1) OverlayPhase.Multiple else OverlayPhase.Tracking,
            onLabelTapped = onSelect,
            topInsetPx = topInsetPx,
            showCrosshair = false,
        )
    }
}
