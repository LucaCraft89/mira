// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner

import android.graphics.Bitmap
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import io.github.lucacraft89.mira.core.scanner.debug.DebugQuads
import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import io.github.lucacraft89.mira.core.scanner.tracker.TrackerState
import kotlinx.coroutines.flow.StateFlow

/** Camera hardware state the UI needs to render the controls. */
data class CameraUiState(
    val isFront: Boolean = false,
    val hasFrontCamera: Boolean = false,
    val torchAvailable: Boolean = false,
    val torchOn: Boolean = false,
    val zoomRatio: Float = 1f,
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 1f,
    val bound: Boolean = false,
)

/** A code decoded from a still image (gallery / share-in). [corners] are the 4 quad corners in bitmap pixels, when known. */
data class DecodedCode(val text: String, val format: String, val corners: List<Point>? = null)

/**
 * The single seam between the scanner UI and the camera/decoder pipeline.
 * All UI-thread-safe: methods may be called from the main thread; state is exposed as flows.
 *
 * Coordinates in [trackerState] overlays are in *viewfinder pixels* (the size passed to [setViewSize]),
 * so the overlay Canvas can draw them directly on top of the viewfinder.
 */
interface ScannerController {
    val trackerState: StateFlow<TrackerState>
    val cameraState: StateFlow<CameraUiState>

    /** Colours/density for outlines drawn into the camera frame. */
    fun setOverlayStyle(style: OverlayStyle)

    /** Live-tunable pipeline knobs (also drives the debug overlay). */
    val tuning: StateFlow<TrackingTuning>
    fun setTuning(tuning: TrackingTuning)

    /** Stats snapshots, published ~4x/s while `tuning.debugEnabled`. */
    val debugStats: StateFlow<DebugStats>

    /** Raw vs dead-reckoned quads, updated per frame while `tuning.debugEnabled`. */
    val debugQuads: StateFlow<DebugQuads>

    /** Feed this to `CameraXViewfinder`. Null until the camera is bound. */
    val surfaceRequest: StateFlow<SurfaceRequest?>

    /** Bind the camera to [owner]'s lifecycle. Requires CAMERA permission to be granted. */
    fun start(owner: LifecycleOwner)

    /** Report the viewfinder size in px; analysis and preview are cropped to this aspect ratio. */
    fun setViewSize(widthPx: Int, heightPx: Int)

    fun setTorch(on: Boolean)
    fun toggleCamera()

    /** User-driven zoom (slider). Cancels auto-zoom for a few seconds. */
    fun setZoomRatio(ratio: Float)

    /** Pinch gesture: multiplies the current zoom by [scaleFactor]. Cancels auto-zoom for a few seconds. */
    fun pinchZoom(scaleFactor: Float)

    /** Tap-to-focus at viewfinder pixel coordinates. */
    fun focusAt(xPx: Float, yPx: Float)

    /** Tap on an overlay label: pin that code to the dock. */
    fun onLabelTapped(id: String)

    /** The ✕ button. */
    fun dismiss()

    /** Acknowledge one-shot events up to and including [upToId] (see ScannerTracker.consumeEvents). */
    fun consumeEvents(upToId: Long)

    /** Pause (unbind the camera, e.g. while a picked image is shown) or resume the live camera. */
    fun setPaused(paused: Boolean)

    /** Decode every code in a still image, with all robustness options on. Safe to call off the main thread. */
    suspend fun decodeImage(bitmap: Bitmap): List<DecodedCode>

    fun release()
}

/** Creates the real CameraX + zxing-cpp controller. */
fun createScannerController(context: android.content.Context): ScannerController =
    CameraScannerController(context.applicationContext)
