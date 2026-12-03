// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Rational
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionFilter
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.effects.OverlayEffect
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import io.github.lucacraft89.mira.core.scanner.debug.DebugQuads
import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.MotionHint
import io.github.lucacraft89.mira.core.scanner.debug.StatsCollector
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import io.github.lucacraft89.mira.core.scanner.decode.AnalysisSizes
import io.github.lucacraft89.mira.core.scanner.decode.CodeFormats
import io.github.lucacraft89.mira.core.scanner.decode.DecodePass
import io.github.lucacraft89.mira.core.scanner.decode.FpsRanges
import io.github.lucacraft89.mira.core.scanner.decode.LumaDecoder
import io.github.lucacraft89.mira.core.scanner.decode.LumaFrame
import io.github.lucacraft89.mira.core.scanner.decode.PositionMapper
import io.github.lucacraft89.mira.core.scanner.decode.ScanPlan
import io.github.lucacraft89.mira.core.scanner.inertial.GyroBuffer
import io.github.lucacraft89.mira.core.scanner.inertial.GyroSource
import io.github.lucacraft89.mira.core.scanner.overlay.Affine
import io.github.lucacraft89.mira.core.scanner.overlay.FrameOutline
import io.github.lucacraft89.mira.core.scanner.overlay.FrameOutlineRenderer
import io.github.lucacraft89.mira.core.scanner.overlay.UprightGeometry
import io.github.lucacraft89.mira.core.scanner.track.DecodedQuad
import io.github.lucacraft89.mira.core.scanner.track.FramePrep
import io.github.lucacraft89.mira.core.scanner.track.FrameResult
import io.github.lucacraft89.mira.core.scanner.track.MotionSource
import io.github.lucacraft89.mira.core.scanner.track.TrackingEngine
import io.github.lucacraft89.mira.core.scanner.track.VisionMiss
import io.github.lucacraft89.mira.core.scanner.tracker.Clock
import io.github.lucacraft89.mira.core.scanner.tracker.Detection
import io.github.lucacraft89.mira.core.scanner.tracker.Frame
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import io.github.lucacraft89.mira.core.scanner.tracker.ScannerTracker
import io.github.lucacraft89.mira.core.scanner.tracker.TrackerState
import io.github.lucacraft89.mira.core.scanner.zoom.AutoZoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import zxingcpp.BarcodeReader
import androidx.camera.effects.Frame as PreviewFrame

/**
 * CameraX + zxing-cpp implementation of [ScannerController].
 *
 * Preview and analysis are bound through one [ViewPort] so both are cropped to the viewfinder's
 * aspect ratio; analysis corner positions then map to viewfinder pixels by plain scaling
 * (see [PositionMapper]). Detected-but-undecodable symbols (zxing-cpp `returnErrors`) feed auto-zoom
 * so small codes are approached before they can be read.
 */
internal class CameraScannerController(private val context: Context) : ScannerController {

    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val analysisExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "mira-analysis").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val tracker = ScannerTracker(Clock { SystemClock.elapsedRealtime() })
    private val plan = ScanPlan()
    private val autoZoom = AutoZoom()
    private val reader = BarcodeReader()

    private val _trackerState = MutableStateFlow(tracker.state)
    override val trackerState: StateFlow<TrackerState> = _trackerState.asStateFlow()

    private val _cameraState = MutableStateFlow(CameraUiState())
    override val cameraState: StateFlow<CameraUiState> = _cameraState.asStateFlow()

    private val _tuning = MutableStateFlow(TrackingTuning())
    override val tuning: StateFlow<TrackingTuning> = _tuning.asStateFlow()
    private val _debugStats = MutableStateFlow(DebugStats())
    override val debugStats: StateFlow<DebugStats> = _debugStats.asStateFlow()
    private val _debugQuads = MutableStateFlow(DebugQuads())
    override val debugQuads: StateFlow<DebugQuads> = _debugQuads.asStateFlow()

    override fun setTuning(tuning: TrackingTuning) {
        val old = _tuning.value
        _tuning.value = tuning
        if (old.targetFps != tuning.targetFps) fpsRangeFailed = false
        if (old.analysisHeight != tuning.analysisHeight || old.targetFps != tuning.targetFps || old.frameOverlay != tuning.frameOverlay) bindIfReady()
    }

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)
    override val surfaceRequest: StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()

    @Volatile private var viewWidth = 0
    @Volatile private var viewHeight = 0
    private var owner: LifecycleOwner? = null
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var useFront = false
    private var released = false
    @Volatile private var paused = false
    private var fpsRangeFailed = false
    private var frameIndex = 0L
    private var tickJob: kotlinx.coroutines.Job? = null

    private var zoomObserver: Observer<androidx.camera.core.ZoomState>? = null
    private var torchObserver: Observer<Int>? = null

    @Volatile private var zoomSnapshot = ZoomSnapshot(1f, 1f, 1f)
    private data class ZoomSnapshot(val ratio: Float, val min: Float, val max: Float)

    // ---- lifecycle -------------------------------------------------------------------------

    override fun start(owner: LifecycleOwner) {
        check(!released) { "controller released" }
        this.owner = owner
        runCatching { gyro.start() }
        if (tickJob == null) {
            tickJob = scope.launch {
                var sinceStats = 0L
                while (true) {
                    delay(TICK_MS)
                    _trackerState.value = tracker.onTick()
                    sinceStats += TICK_MS
                    if (sinceStats >= STATS_EVERY_MS) {
                        sinceStats = 0
                        if (_tuning.value.debugEnabled) publishDebugStats()
                    }
                }
            }
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (released) return@addListener
            provider = future.get()
            bindIfReady()
        }, mainExecutor)
    }

    override fun setViewSize(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        if (widthPx == viewWidth && heightPx == viewHeight) return
        viewWidth = widthPx
        viewHeight = heightPx
        bindIfReady()
    }

    override fun release() {
        if (released) return
        released = true
        tickJob?.cancel()
        unbind()
        scope.cancel()
        runCatching { gyro.stop() }
        runCatching { overlayEffect?.close() }
        overlayThread?.quitSafely()
        decodeExecutor.shutdown()
        analysisExecutor.shutdown()
        analysisExecutor.awaitTermination(500, TimeUnit.MILLISECONDS)
        _surfaceRequest.value = null
    }

    private fun display(): Display? =
        ContextCompat.getSystemService(context, DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

    override fun setPaused(paused: Boolean) {
        if (this.paused == paused) return
        this.paused = paused
        if (paused) {
            runCatching { gyro.stop() }
            unbind()
            engine.reset()
            decodeResults.clear()
            _surfaceRequest.value = null
            _cameraState.value = _cameraState.value.copy(bound = false)
        } else {
            runCatching { gyro.start() }
            bindIfReady()
        }
    }

    private fun bindIfReady() {
        if (paused) return
        engine.reset()
        decodeResults.clear()
        stats.reset()
        val provider = provider ?: return
        val owner = owner ?: return
        if (viewWidth <= 0 || viewHeight <= 0 || released) return

        val rotation = display()?.rotation ?: Surface.ROTATION_0
        val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

        // Frame rate: 60 fps roughly halves the camera pipeline delay; only requested when the device advertises it.
        val tuningNow = _tuning.value
        val fpsRange = if (fpsRangeFailed) null else runCatching {
            FpsRanges.choose(
                tuningNow.targetFps,
                provider.getCameraInfo(selector).supportedFrameRateRanges.map { it.lower to it.upper },
            )
        }.getOrNull()
        fpsRangeText = when {
            fpsRange != null -> FpsRanges.describe(fpsRange)
            tuningNow.targetFps > 30 -> "default (${tuningNow.targetFps} fps unsupported)"
            else -> "default"
        }
        val previewBuilder = Preview.Builder().setTargetRotation(rotation)
        if (fpsRange != null) previewBuilder.setTargetFrameRate(Range(fpsRange.first, fpsRange.second))
        val preview = previewBuilder.build().also {
            it.setSurfaceProvider(mainExecutor) { request -> _surfaceRequest.value = request }
        }
        val analysis = ImageAnalysis.Builder()
            .setTargetRotation(rotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(analysisResolution(tuningNow.analysisHeight))
            .build()
            .also { it.setAnalyzer(analysisExecutor, ::analyze) }

        val viewPort = ViewPort.Builder(Rational(viewWidth, viewHeight), rotation)
            .setScaleType(ViewPort.FILL_CENTER)
            .build()
        val groupBuilder = UseCaseGroup.Builder().setViewPort(viewPort).addUseCase(preview).addUseCase(analysis)
        val effect = if (tuningNow.frameOverlay) runCatching { createOverlayEffect() }.getOrNull() else null
        if (effect != null) groupBuilder.addEffect(effect)
        val group = groupBuilder.build()

        try {
            detachObservers()
            provider.unbindAll()
            // Drop the old request so the viewfinder tears its surface down and builds a fresh one for the new
            // size/rotation; reusing the previous surface left a black preview after the first orientation change.
            _surfaceRequest.value = null
            runCatching { overlayEffect?.close() }
            overlayEffect = effect
            val cam = provider.bindToLifecycle(owner, selector, group)
            camera = cam
            attachObservers(cam, owner, provider)
        } catch (e: Exception) {
            if (effect != null) {
                // The frame effect did not bind on this device: fall back to Compose outlines and try again once.
                runCatching { effect.close() }
                overlayEffect = null
                _tuning.value = _tuning.value.copy(frameOverlay = false)
                bindIfReady()
                return
            }
            if (fpsRange != null) {
                // The requested frame rate did not work with this stream combination: fall back to the default once
                // (the flag also stops a 30 fps request from being retried, since 30 now asks for a range too).
                fpsRangeFailed = true
                _tuning.value = _tuning.value.copy(targetFps = 30)
                fpsRangeText = "default (${tuningNow.targetFps} fps failed)"
                bindIfReady()
                return
            }
            // Camera unavailable / in use. Surface as "not bound"; the UI shows the idle state.
            camera = null
            _cameraState.value = _cameraState.value.copy(bound = false)
        }
    }

    /**
     * 16:9 (the viewfinder is a tall phone screen, so 4:3 only wastes pixels to the crop), at most [maxShortEdge] on
     * the short edge. CameraX's own preference order is kept; [AnalysisSizes] only removes what is too large.
     */
    private fun analysisResolution(maxShortEdge: Int): ResolutionSelector = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
        .setResolutionStrategy(
            ResolutionStrategy(Size(maxShortEdge * 16 / 9, maxShortEdge), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        )
        .setResolutionFilter(ResolutionFilter { sizes, _ ->
            val kept = AnalysisSizes.filter(sizes.map { it.width to it.height }, maxShortEdge)
            sizes.filter { (it.width to it.height) in kept }
        })
        .build()

    private fun unbind() {
        detachObservers()
        runCatching { provider?.unbindAll() }
        camera = null
    }

    private fun attachObservers(cam: Camera, owner: LifecycleOwner, provider: ProcessCameraProvider) {
        val info = cam.cameraInfo
        val zo = Observer<androidx.camera.core.ZoomState> { z ->
            zoomSnapshot = ZoomSnapshot(z.zoomRatio, z.minZoomRatio, z.maxZoomRatio)
            _cameraState.value = _cameraState.value.copy(
                zoomRatio = z.zoomRatio, minZoomRatio = z.minZoomRatio, maxZoomRatio = z.maxZoomRatio,
            )
        }
        val to = Observer<Int> { t ->
            _cameraState.value = _cameraState.value.copy(torchOn = t == androidx.camera.core.TorchState.ON)
        }
        zoomObserver = zo
        torchObserver = to
        info.zoomState.observe(owner, zo)
        info.torchState.observe(owner, to)
        _cameraState.value = _cameraState.value.copy(
            bound = true,
            isFront = useFront,
            torchAvailable = info.hasFlashUnit(),
            hasFrontCamera = runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false),
        )
    }

    private fun detachObservers() {
        val info = camera?.cameraInfo ?: return
        zoomObserver?.let { info.zoomState.removeObserver(it) }
        torchObserver?.let { info.torchState.removeObserver(it) }
        zoomObserver = null
        torchObserver = null
    }

    // ---- analysis --------------------------------------------------------------------------
    //
    // One camera stream, three threads:
    //  * analysis (every frame): copy the crop once, downsample it, run the tracking engine, apply finished decodes,
    //    publish outlines; hand the copied crop to the decoder when it is idle (no second copy);
    //  * decode (whenever idle): zxing-cpp on the handed-over crop; results go back to the analysis thread, which
    //    carries them forward from their own frame to the current one;
    //  * overlay (every preview frame): look the outlines up by the preview frame's sensor timestamp and draw them
    //    into that frame.

    private val decodeExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "mira-decode").apply { isDaemon = true } }
    private val decoder = LumaDecoder(reader)
    private val decodeBusy = AtomicBoolean(false)

    /** A finished decode, applied by the analysis thread at its next frame. */
    private class DecodeOutcome(
        val frameTsNs: Long,
        val captureMs: Long,
        val codes: List<Triple<String, String, List<Point>>>, // text, format, upright corners
        val biggest: Float?,
        val decodeMs: Float,
    )

    private val decodeResults = ConcurrentLinkedQueue<DecodeOutcome>()

    // Buffers: the crop the analysis thread fills, and the one the decoder returns when done (ping-pong, no copies).
    private var cropBuf = ByteArray(0)
    private val spareCrop = AtomicReference<ByteArray?>(null)
    private var smallScratch = ByteArray(0)
    private var smallOut = ByteArray(0)

    @Volatile private var selfTestScheduled = false
    @Volatile private var selfTestDone = false

    private val stats = StatsCollector()
    private val gyroBuffer = GyroBuffer()
    private val gyro = GyroSource(context, gyroBuffer)
    private val engine = TrackingEngine(gyroBuffer)

    /** Texts of tracked codes that are 1D barcodes (analysis thread only), to report their re-sync apart. */
    private val linearCodes = HashSet<String>()

    @Volatile private var fpsRangeText = "-"
    @Volatile private var lastRaw: Map<String, List<Point>> = emptyMap()
    @Volatile private var lastAnalysisSize = "-"
    @Volatile private var lastTrackingSize = "-"
    @Volatile private var lastCropText = "-"
    @Volatile private var lastAutoZoomRatio = 0f
    @Volatile private var lastAutoZoomAtMs = 0L
    @Volatile private var lastResult: FrameResult? = null
    private var lastDisplayRotation = -1

    /** Smoothed capture -> analyzer delay and capture -> preview draw delay (ms), for the Compose look-ahead. */
    @Volatile private var frameAgeMs = ASSUMED_PIPELINE_MS.toFloat()
    @Volatile private var previewAgeMs = Float.NaN

    // ---- frame-synchronised outlines (CameraX OverlayEffect) ----
    /** Geometry of the newest analysis frame: lets upright crop px be re-expressed in any preview frame's buffer. */
    private class FrameGeom(
        val captureNs: Long,
        val uprightToAnalysisBuffer: Affine,
        val analysisSensorToBuffer: Affine,
        /** upright crop px -> viewfinder px */
        val viewPerUprightX: Float,
        val viewPerUprightY: Float,
        val realtimeClock: Boolean,
    )

    @Volatile private var frameGeom: FrameGeom? = null
    @Volatile private var overlayStyle = OverlayStyle()
    private var overlayThread: HandlerThread? = null
    private var overlayEffect: OverlayEffect? = null
    private val outlineRenderer = FrameOutlineRenderer()
    private val matrixValues = FloatArray(9)

    override fun setOverlayStyle(style: OverlayStyle) {
        overlayStyle = style
    }

    private fun createOverlayEffect(): OverlayEffect {
        val thread = overlayThread ?: GuardedHandlerThread("mira-overlay") { overlayFailed() }.also { it.start(); overlayThread = it }
        return OverlayEffect(CameraEffect.PREVIEW, 0, SafeHandler(thread.looper) { overlayFailed() }) {
            // The effect failed at runtime: fall back to the Compose outlines.
            _tuning.value = _tuning.value.copy(frameOverlay = false)
        }.also { effect -> effect.setOnDrawListener { frame -> drawOutlines(frame) } }
    }

    /**
     * A looper thread that survives exceptions thrown by messages. The crash seen in 0.1.1 came from
     * `SurfaceTexture`'s own internal handler (`updateTexImage` on a surface being torn down), which shares this
     * looper but is not our [SafeHandler], so only the looper itself can catch it. Re-entering `Looper.loop()` after
     * an exception is safe: the failed message is already gone and the queue is intact.
     */
    private class GuardedHandlerThread(name: String, private val onFailure: () -> Unit) : HandlerThread(name) {
        override fun onLooperPrepared() {
            while (true) {
                try {
                    android.os.Looper.loop()
                    return // the looper was quit
                } catch (e: RuntimeException) {
                    onFailure()
                }
            }
        }
    }

    /**
     * CameraX renders the effect on our thread and can throw from its own runnables (e.g. `updateTexImage` on a preview
     * surface that is being torn down by a rebind/release). Uncaught, that kills the app, so swallow it and fall back
     * to the Compose outlines.
     */
    private class SafeHandler(looper: android.os.Looper, private val onFailure: () -> Unit) : Handler(looper) {
        override fun dispatchMessage(msg: android.os.Message) {
            try {
                super.dispatchMessage(msg)
            } catch (e: RuntimeException) {
                onFailure()
            }
        }
    }

    private fun overlayFailed() {
        if (released) return
        if (_tuning.value.frameOverlay) _tuning.value = _tuning.value.copy(frameOverlay = false)
    }

    /**
     * Called on the overlay thread for every preview frame, just before it is displayed. The outlines are looked up
     * for this frame's own sensor timestamp: preview and analysis frames come from the same captures, so this is an
     * exact match (or a sub-frame interpolation) instead of a guess about pipeline latency.
     */
    private fun drawOutlines(frame: PreviewFrame): Boolean {
        val canvas = frame.overlayCanvas
        outlineRenderer.clear(canvas)
        val tuning = _tuning.value
        if (!tuning.frameOverlay) return true
        val geom = frameGeom ?: return true
        val frameNs = frame.timestampNanos
        if (geom.realtimeClock) {
            val age = (SystemClock.elapsedRealtimeNanos() - frameNs) / 1_000_000f
            if (age in 0f..1000f) previewAgeMs = if (previewAgeMs.isNaN()) age else previewAgeMs + (age - previewAgeMs) * 0.1f
        }
        if (tuning.debugEnabled) stats.onPreview(SystemClock.elapsedRealtime(), (frameNs - geom.captureNs) / 1_000_000f)
        val state = tracker.state
        if (state.overlays.isEmpty() || viewWidth <= 0) return true

        frame.sensorToBufferTransform.getValues(matrixValues)
        val toBuffer = UprightGeometry.uprightToPreviewBuffer(
            geom.uprightToAnalysisBuffer, geom.analysisSensorToBuffer, Affine.fromMatrixValues(matrixValues),
        ) ?: return true
        val quads = if (tuning.motionTracking) engine.quadsAt(frameNs) else emptyMap()
        val outlines = state.overlays.map { item ->
            val upright = quads[item.id] ?: item.corners.map { Point(it.x / geom.viewPerUprightX, it.y / geom.viewPerUprightY) }
            FrameOutline(upright.map(toBuffer::map), item.isDocked)
        }
        val crop = frame.cropRect
        val uprightW = if (Math.floorMod(frame.rotationDegrees, 180) == 90) crop.height() else crop.width()
        val bufferPerScreenPx = uprightW.toFloat() / viewWidth
        // With the debug overlay on, in-frame outlines are green so they can be told apart from the Compose ones.
        outlineRenderer.draw(canvas, outlines, overlayStyle, bufferPerScreenPx, if (tuning.debugEnabled) 0xFF00E676.toInt() else null)
        return true
    }

    private fun analyze(image: ImageProxy) {
        val t0 = System.nanoTime()
        try {
            val vw = viewWidth.toFloat()
            val vh = viewHeight.toFloat()
            if (vw <= 0f || vh <= 0f) return
            val tuning = _tuning.value
            if (!selfTestScheduled) {
                selfTestScheduled = true
                decodeExecutor.execute {
                    runCatching { decoder.selfTest() }
                    selfTestDone = true
                }
            }

            val crop = image.cropRect
            val rotation = image.imageInfo.rotationDegrees
            val plane = image.planes[0]
            if (plane.pixelStride != 1) return
            val cw = crop.width()
            val ch = crop.height()
            if (cropBuf.size < cw * ch) cropBuf = ByteArray(cw * ch)
            FramePrep.copyCrop(plane.buffer, plane.rowStride, crop.left, crop.top, cw, ch, cropBuf)
            val (rw, rh) = FramePrep.uprightSize(cw, ch, rotation)
            val sx = vw / rw
            val sy = vh / rh

            // Capture time: the sensor timestamp when it is on the elapsedRealtime clock (checked by plausibility),
            // otherwise arrival minus an assumed pipeline delay. The engine itself only needs the timestamps to be
            // monotonic and shared with the preview frames, which they are on any clock.
            val arrivalMs = SystemClock.elapsedRealtime()
            val tsNs = image.imageInfo.timestamp
            val ageNs = SystemClock.elapsedRealtimeNanos() - tsNs
            val realtimeClock = ageNs in 0..2_000_000_000L
            val captureMs = if (realtimeClock) tsNs / 1_000_000 else arrivalMs - ASSUMED_PIPELINE_MS
            val ageMs = if (realtimeClock) ageNs / 1_000_000f else null
            if (ageMs != null) frameAgeMs += (ageMs - frameAgeMs) * 0.1f

            val displayRotation = display()?.rotation ?: 0
            if (displayRotation != lastDisplayRotation) {
                // The gyro axes map to the image differently now: the learned model no longer applies.
                lastDisplayRotation = displayRotation
                engine.gyroModel.reset()
            }

            if (tuning.frameOverlay) {
                image.imageInfo.sensorToBufferTransformMatrix.getValues(matrixValues)
                frameGeom = FrameGeom(
                    captureNs = tsNs,
                    uprightToAnalysisBuffer = UprightGeometry.uprightToBuffer(rotation, cw, ch, crop.left, crop.top),
                    analysisSensorToBuffer = Affine.fromMatrixValues(matrixValues),
                    viewPerUprightX = sx,
                    viewPerUprightY = sy,
                    realtimeClock = realtimeClock,
                )
            }
            lastAnalysisSize = "${image.width}x${image.height}"
            lastCropText = "crop ${cw}x$ch+${crop.left}+${crop.top}  rot $rotation"

            fun toView(c: List<Point>) = c.map { Point(it.x * sx, it.y * sy) }

            // 1) decodes that finished since the last frame
            val outcomes = ArrayList<DecodeOutcome>()
            while (true) outcomes += decodeResults.poll() ?: break

            // 2) tracking
            var prepMs = 0f
            var result: FrameResult? = null
            if (tuning.motionTracking) {
                val tP = System.nanoTime()
                val factor = FramePrep.factorFor(cw, ch)
                val n = (cw / factor) * (ch / factor)
                if (smallScratch.size < n) smallScratch = ByteArray(n)
                if (smallOut.size < n) smallOut = ByteArray(n)
                val small = FramePrep.downsampleUpright(cropBuf, cw, ch, rotation, factor, smallScratch, smallOut)
                prepMs = (System.nanoTime() - tP) / 1_000_000f
                lastTrackingSize = "${small.width}x${small.height} (1/$factor)"
                for (o in outcomes) for ((text, format, _) in o.codes) {
                    if (CodeFormats.isLinear(format)) linearCodes += text else linearCodes -= text
                }
                for (o in outcomes) engine.submitDecode(o.frameTsNs, o.codes.map { DecodedQuad(it.first, it.third) })
                val useGyro = tuning.inertial && realtimeClock && gyro.available && !useFront
                result = engine.onFrame(small, factor.toFloat(), tsNs, zoomSnapshot.ratio, useGyro)
                lastResult = result
                for ((text, e) in result.resyncErrors) stats.onResync(arrivalMs, e * sx, linearCodes.contains(text))
            }

            // 3) the UI tracker: decodes (codes appear, dock, events), then motion (outlines move)
            for (o in outcomes) {
                val detections = o.codes.map { (text, format, raw) ->
                    Detection(text, format, toView(result?.tracks?.get(text) ?: raw))
                }
                _trackerState.value = tracker.onFrame(Frame(vw, vh, detections))
                applyAutoZoom(o.biggest)
                stats.onDecode(arrivalMs, o.decodeMs, (arrivalMs - o.captureMs).toFloat())
                lastRaw = o.codes.associate { it.first to toView(it.third) }
            }
            if (result != null && result.tracks.isNotEmpty()) {
                val view = result.tracks.mapValues { (_, c) -> toView(c) }
                val hint = MotionHint(
                    validAtMs = captureMs,
                    vx = result.velocityX * sx,
                    vy = result.velocityY * sy,
                    displayAgeMs = if (previewAgeMs.isNaN()) frameAgeMs else previewAgeMs,
                )
                _trackerState.value = tracker.onMotion(view, hint, trusted = result.trusted)
                if (tuning.debugEnabled) _debugQuads.value = DebugQuads(lastRaw.values.toList(), view.values.toList())
            } else if (tuning.debugEnabled && _debugQuads.value.reckoned.isNotEmpty()) {
                _debugQuads.value = DebugQuads(lastRaw.values.toList(), emptyList())
            }

            // 4) hand this frame's crop to the decoder if it is idle (ownership moves; we take the spare buffer)
            if (decodeBusy.compareAndSet(false, true)) {
                val frame = LumaFrame(cropBuf, cw, ch, rotation)
                cropBuf = spareCrop.getAndSet(null)?.takeIf { it.size >= cw * ch } ?: ByteArray(cw * ch)
                val pass = plan.passFor(frameIndex++)
                decodeExecutor.execute { decode(frame, tsNs, captureMs, pass) }
            }

            stats.onAnalysis(
                arrivalMs, (System.nanoTime() - t0) / 1_000_000f, prepMs, result?.motionMs ?: 0f, result?.source,
                result?.inliers ?: 0, result?.confidence ?: 0f, ageMs, result?.points ?: 0, result?.visionMiss ?: VisionMiss.None,
            )
        } catch (_: Throwable) {
            // A bad frame must never kill the analysis loop.
        } finally {
            image.close()
        }
    }

    private fun decode(frame: LumaFrame, frameTsNs: Long, captureMs: Long, pass: DecodePass) {
        try {
            val options = BarcodeReader.Options(
                tryHarder = true,
                tryDownscale = pass.tryDownscale,
                tryInvert = pass.tryInvert,
                tryRotate = pass.tryRotate,
                textMode = BarcodeReader.TextMode.PLAIN,
            )
            val t0 = System.nanoTime()
            val results = decoder.decode(frame, options)
            val decodeMs = (System.nanoTime() - t0) / 1_000_000f
            val seen = HashSet<String>()
            val codes = ArrayList<Triple<String, String, List<Point>>>()
            var biggest: Float? = null
            for (r in results) {
                val text = r.text
                if (text.isNullOrEmpty()) continue
                if (r.error != null && r.error?.type != BarcodeReader.ErrorType.NONE) continue
                if (!seen.add(text)) continue
                val p = r.position
                val corners = listOf(p.topLeft, p.topRight, p.bottomRight, p.bottomLeft).map { Point(it.x.toFloat(), it.y.toFloat()) }
                codes += Triple(text, r.format.name, corners)
                val size = PositionMapper.sizeFraction(corners, frame.uprightWidth, frame.uprightHeight)
                if (size > 0f) biggest = maxOf(biggest ?: 0f, size)
            }
            decodeResults.add(DecodeOutcome(frameTsNs, captureMs, codes, biggest, decodeMs))
        } catch (_: Throwable) {
            // keep decoding
        } finally {
            spareCrop.set(frame.data)
            decodeBusy.set(false)
        }
    }

    private fun applyAutoZoom(sizeFraction: Float?) {
        val z = zoomSnapshot
        val now = SystemClock.elapsedRealtime()
        val next = autoZoom.update(now, sizeFraction, z.ratio, z.min, z.max) ?: return
        lastAutoZoomRatio = next
        lastAutoZoomAtMs = now
        camera?.cameraControl?.setZoomRatio(next)
    }

    /** Publishes a stats snapshot (descriptive fields filled in here, numbers from the collector). */
    private fun publishDebugStats() {
        val now = SystemClock.elapsedRealtime()
        val tuning = _tuning.value
        val t = tracker.state
        val z = zoomSnapshot
        val r = lastResult
        val geom = frameGeom
        val model = engine.gyroModel
        val base = DebugStats(
            decodePath = when {
                !selfTestDone -> "pending"
                decoder.useRgbaFallback -> "RGBA fallback"
                else -> "A8 luma"
            },
            analysisResolution = lastAnalysisSize,
            trackingResolution = lastTrackingSize,
            cropAndRotation = lastCropText,
            viewSize = "${viewWidth}x$viewHeight",
            zoomRatio = z.ratio,
            lastAutoZoom = if (lastAutoZoomAtMs == 0L) "-" else "%.2fx %.1fs ago".format(lastAutoZoomRatio, (now - lastAutoZoomAtMs) / 1000f),
            trackedCodes = t.overlays.size,
            independentCodes = r?.locallyTracked ?: 0,
            phase = t.phase.name,
            velocityX = (r?.velocityX ?: 0f) * (geom?.viewPerUprightX ?: 1f),
            velocityY = (r?.velocityY ?: 0f) * (geom?.viewPerUprightY ?: 1f),
            gyroState = when {
                !tuning.inertial -> "off"
                useFront -> "off (front camera)"
                !gyro.available -> "no gyroscope"
                model.trusted -> "active"
                else -> "learning"
            },
            gyroHz = gyroBuffer.rateHz(),
            gyroLagMs = model.lagMs.toFloat(),
            gyroR2X = model.r2x,
            gyroR2Y = model.r2y,
            fpsRange = fpsRangeText,
        )
        val snap = stats.snapshot(now, base)
        val display = if (previewAgeMs.isNaN()) frameAgeMs else previewAgeMs
        // What the Compose layer adds right now: from the analysis frame to the preview frame on screen, plus lead.
        val lead = if (tuning.prediction) (frameAgeMs - display + tuning.leadMs).coerceIn(0f, 150f) else 0f
        _debugStats.value = snap.copy(appliedLeadMs = lead)
    }

    // ---- commands --------------------------------------------------------------------------

    override fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    override fun toggleCamera() {
        useFront = !useFront
        bindIfReady()
    }

    override fun setZoomRatio(ratio: Float) {
        autoZoom.onUserZoom(SystemClock.elapsedRealtime())
        val z = zoomSnapshot
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(z.min, z.max))
    }

    override fun pinchZoom(scaleFactor: Float) {
        val z = zoomSnapshot
        setZoomRatio(z.ratio * scaleFactor)
    }

    override fun focusAt(xPx: Float, yPx: Float) {
        val cam = camera ?: return
        val display = display() ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val factory = DisplayOrientedMeteringPointFactory(display, cam.cameraInfo, viewWidth.toFloat(), viewHeight.toFloat())
        val point = factory.createPoint(xPx, yPx)
        cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
    }

    override fun onLabelTapped(id: String) {
        _trackerState.value = tracker.onLabelTapped(id)
    }

    override fun dismiss() {
        _trackerState.value = tracker.onDismiss()
    }

    override fun consumeEvents(upToId: Long) {
        _trackerState.value = tracker.consumeEvents(upToId)
    }

    // ---- stills ----------------------------------------------------------------------------

    override suspend fun decodeImage(bitmap: Bitmap): List<DecodedCode> = withContext(Dispatchers.Default) {
        val still = ScanPlan.STILL
        val stillReader = BarcodeReader(
            BarcodeReader.Options(
                tryHarder = true,
                tryDownscale = still.tryDownscale,
                tryInvert = still.tryInvert,
                tryRotate = still.tryRotate,
                textMode = BarcodeReader.TextMode.PLAIN,
            ),
        )
        val source = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        stillReader.read(source)
            .mapNotNull { r ->
                val text = r.text?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val p = r.position
                val corners = listOf(p.topLeft, p.topRight, p.bottomRight, p.bottomLeft).map { Point(it.x.toFloat(), it.y.toFloat()) }
                DecodedCode(text, r.format.name, corners)
            }
            .distinctBy { it.text }
    }

    private companion object {
        const val TICK_MS = 100L
        const val STATS_EVERY_MS = 300L

        /** Assumed capture -> analyzer delay when the sensor clock is not comparable with elapsedRealtime. */
        const val ASSUMED_PIPELINE_MS = 60L
    }
}
