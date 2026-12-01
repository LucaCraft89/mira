// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import android.graphics.Bitmap
import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import io.github.lucacraft89.mira.core.scanner.CameraUiState
import io.github.lucacraft89.mira.core.scanner.DecodedCode
import io.github.lucacraft89.mira.core.scanner.ScannerController
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import io.github.lucacraft89.mira.core.scanner.tracker.ScanEvent
import io.github.lucacraft89.mira.core.scanner.tracker.TrackerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** In-memory [ScannerController] for previews and tests: no camera, state is set by hand. */
class FakeScannerController(initial: TrackerState = TrackerState()) : ScannerController {
    private val _tracker = MutableStateFlow(initial)
    private val _camera = MutableStateFlow(
        CameraUiState(hasFrontCamera = true, torchAvailable = true, zoomRatio = 1f, maxZoomRatio = 8f, bound = true),
    )
    override val trackerState: StateFlow<TrackerState> = _tracker
    override val cameraState: StateFlow<CameraUiState> = _camera
    override val surfaceRequest: StateFlow<SurfaceRequest?> = MutableStateFlow(null)

    var decodeResult: List<DecodedCode> = emptyList()
    val consumedUpTo = mutableListOf<Long>()
    var released = false
        private set
    var viewWidth = 0
        private set
    var viewHeight = 0
        private set

    fun show(text: String, format: String = "QRCode", corners: List<Point> = DEFAULT_CORNERS) {
        _tracker.value = TrackerState(
            phase = OverlayPhase.Tracking,
            overlays = listOf(OverlayItem(text, text, format, corners, isDocked = true)),
            docked = DockedCode(text, format),
        )
    }

    fun emit(events: List<ScanEvent>) = _tracker.update { it.copy(events = events) }

    override fun start(owner: LifecycleOwner) = Unit
    override fun setViewSize(widthPx: Int, heightPx: Int) {
        viewWidth = widthPx
        viewHeight = heightPx
    }

    override fun setTorch(on: Boolean) = _camera.update { it.copy(torchOn = on) }
    override fun toggleCamera() = _camera.update { it.copy(isFront = !it.isFront) }
    override fun setZoomRatio(ratio: Float) = _camera.update { it.copy(zoomRatio = ratio) }
    override fun pinchZoom(scaleFactor: Float) = _camera.update { it.copy(zoomRatio = it.zoomRatio * scaleFactor) }
    override fun focusAt(xPx: Float, yPx: Float) = Unit
    override fun onLabelTapped(id: String) = Unit
    override fun dismiss() = _tracker.update { it.copy(phase = OverlayPhase.Dismissed, overlays = emptyList(), docked = null) }
    override fun consumeEvents(upToId: Long) {
        consumedUpTo += upToId
        _tracker.update { s -> s.copy(events = s.events.filter { it.id > upToId }) }
    }

    override val tuning = kotlinx.coroutines.flow.MutableStateFlow(io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning())
    override fun setTuning(tuning: io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning) { this.tuning.value = tuning }
    override val debugStats = kotlinx.coroutines.flow.MutableStateFlow(io.github.lucacraft89.mira.core.scanner.debug.DebugStats())
    override val debugQuads = kotlinx.coroutines.flow.MutableStateFlow(io.github.lucacraft89.mira.core.scanner.debug.DebugQuads())

    override fun setOverlayStyle(style: io.github.lucacraft89.mira.core.scanner.OverlayStyle) = Unit

    var paused = false
        private set

    override fun setPaused(paused: Boolean) {
        this.paused = paused
    }

    override suspend fun decodeImage(bitmap: Bitmap): List<DecodedCode> = decodeResult
    override fun release() {
        released = true
    }

    companion object {
        val DEFAULT_CORNERS = listOf(Point(200f, 400f), Point(600f, 410f), Point(590f, 800f), Point(190f, 790f))
    }
}
