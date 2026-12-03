// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.Rational
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.camera.core.Camera
import android.os.Handler
import android.os.HandlerThread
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
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.effects.Frame as PreviewFrame
import androidx.camera.effects.OverlayEffect
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import io.github.lucacraft89.mira.core.scanner.debug.DebugQuads
import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.MotionHint
import io.github.lucacraft89.mira.core.scanner.debug.StatsCollector
import io.github.lucacraft89.mira.core.scanner.debug.QuadPredictor
import io.github.lucacraft89.mira.core.scanner.decode.DecodePass
import io.github.lucacraft89.mira.core.scanner.decode.FpsRanges
import io.github.lucacraft89.mira.core.scanner.inertial.AxisMapping
import io.github.lucacraft89.mira.core.scanner.overlay.Affine
import io.github.lucacraft89.mira.core.scanner.overlay.FrameOutline
import io.github.lucacraft89.mira.core.scanner.overlay.FrameOutlineRenderer
import io.github.lucacraft89.mira.core.scanner.overlay.UprightGeometry
import io.github.lucacraft89.mira.core.scanner.inertial.CameraIntrinsics
import io.github.lucacraft89.mira.core.scanner.inertial.GyroBuffer
import io.github.lucacraft89.mira.core.scanner.inertial.LagSearchCalibrator
import io.github.lucacraft89.mira.core.scanner.inertial.GyroSource
import io.github.lucacraft89.mira.core.scanner.inertial.InertialModel
import io.github.lucacraft89.mira.core.scanner.inertial.InertialState
import io.github.lucacraft89.mira.core.scanner.inertial.Intrinsics
import io.github.lucacraft89.mira.core.scanner.inertial.LensFacts
import io.github.lucacraft89.mira.core.scanner.decode.LumaDecoder
import io.github.lucacraft89.mira.core.scanner.decode.LumaFrame
import io.github.lucacraft89.mira.core.scanner.decode.PositionMapper
import io.github.lucacraft89.mira.core.scanner.motion.DeadReckoner
import io.github.lucacraft89.mira.core.scanner.motion.FrameDownsampler
import io.github.lucacraft89.mira.core.scanner.motion.GrayImage
import io.github.lucacraft89.mira.core.scanner.motion.MotionEstimator
import io.github.lucacraft89.mira.core.scanner.motion.Similarity
import io.github.lucacraft89.mira.core.scanner.motion.VelocityEstimator
import io.github.lucacraft89.mira.core.scanner.decode.ScanPlan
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import zxingcpp.BarcodeReader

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

    private val _tuning = MutableStateFlow(io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning())
    override val tuning: StateFlow<io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning> = _tuning.asStateFlow()
    private val _debugStats = MutableStateFlow(io.github.lucacraft89.mira.core.scanner.debug.DebugStats())
    override val debugStats: StateFlow<io.github.lucacraft89.mira.core.scanner.debug.DebugStats> = _debugStats.asStateFlow()
    private val _debugQuads = MutableStateFlow(io.github.lucacraft89.mira.core.scanner.debug.DebugQuads())
    override val debugQuads: StateFlow<io.github.lucacraft89.mira.core.scanner.debug.DebugQuads> = _debugQuads.asStateFlow()

    override fun setTuning(tuning: io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning) {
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
            reckoner.clear()
            _surfaceRequest.value = null
            _cameraState.value = _cameraState.value.copy(bound = false)
        } else {
            runCatching { gyro.start() }
            bindIfReady()
        }
    }

    private fun bindIfReady() {
        if (paused) return
        prevSmall = null
        prevCaptureNs = 0L
        estimator.reset()
        reckoner.clear()
        velocity.reset()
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
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(_tuning.value.analysisHeight * 16 / 9, _tuning.value.analysisHeight),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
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
            lens = CameraIntrinsics.lensFacts(cam.cameraInfo)
            calibrator.reset()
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
    // Two loops share one camera stream:
    //  * every frame (analysis thread): downsample the luminance, estimate camera motion against the previous
    //    frame and push dead-reckoned quads to the tracker, so outlines stay glued to the scene (AR feel);
    //  * whenever the decoder is idle (decode thread): copy the frame, run zxing-cpp, then carry the result
    //    forward through the motion that happened meanwhile and publish it as a real detection.

    private val decodeExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "mira-decode").apply { isDaemon = true } }
    private val decoder = LumaDecoder(reader)
    private val estimator = MotionEstimator()
    private val reckoner = DeadReckoner(MOTION_FACTOR)
    private val decodeBusy = AtomicBoolean(false)
    private var planeBuf = ByteArray(0)
    private val smallBufs = arrayOf(ByteArray(0), ByteArray(0))
    private var smallIdx = 0
    private var prevSmall: GrayImage? = null
    private var lumaReuse: ByteArray? = null

    @Volatile private var selfTestScheduled = false
    @Volatile private var selfTestDone = false

    // Instrumentation and prediction support (see DebugModels.kt).
    private val stats = StatsCollector()
    private val velocity = VelocityEstimator()
    private var prevCaptureNs = 0L

    // Inertial prediction: gyro integration from capture time to display time, validated against vision.
    private val gyroBuffer = GyroBuffer()
    private val gyro = GyroSource(context, gyroBuffer)
    private val calibrator = LagSearchCalibrator()
    @Volatile private var lens: LensFacts = LensFacts.FALLBACK
    @Volatile private var lastBufWidth = 0f
    @Volatile private var lastUprightW = 0
    @Volatile private var displayRotation = 0
    @Volatile private var fpsRangeText = "-"
    // ---- frame-synchronised outlines (CameraX OverlayEffect) ----
    /** Geometry of the newest analysis frame: lets quads (viewfinder px) be re-expressed in any preview frame's buffer. */
    private class FrameGeom(
        val captureNs: Long,
        val viewPerUpright: Float,
        val uprightToAnalysisBuffer: Affine,
        val analysisSensorToBuffer: Affine,
        val realtimeClock: Boolean,
    )

    @Volatile private var frameGeom: FrameGeom? = null
    @Volatile private var overlayStyle = OverlayStyle()
    private var overlayThread: HandlerThread? = null
    private var overlayEffect: OverlayEffect? = null
    private val outlineRenderer = FrameOutlineRenderer()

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

    /** Called on the overlay thread for every preview frame, just before it is displayed. */
    private fun drawOutlines(frame: PreviewFrame): Boolean {
        val canvas = frame.overlayCanvas
        outlineRenderer.clear(canvas)
        val tuning = _tuning.value
        if (!tuning.frameOverlay) return true
        val geom = frameGeom ?: return true
        val state = tracker.state
        if (state.overlays.isEmpty()) return true
        val vw = viewWidth
        if (vw <= 0) return true

        val values = FloatArray(9)
        frame.sensorToBufferTransform.getValues(values)
        val toBuffer = UprightGeometry.viewToPreviewBuffer(
            geom.viewPerUpright, geom.uprightToAnalysisBuffer, geom.analysisSensorToBuffer, Affine.fromMatrixValues(values),
        ) ?: return true

        // The quads are valid at the analysis frame's capture time; this preview frame was captured at its own time.
        // Bridge the (small) gap with the gyro when trusted, else with the measured camera velocity.
        val frameNs = frame.timestampNanos
        val gapMs = (frameNs - geom.captureNs) / 1_000_000f
        val outlines = state.overlays.map { item ->
            val moved = if (geom.realtimeClock && tuning.inertial) predictInertialNs(item.corners, geom.captureNs, frameNs) else null
            val aimed = moved ?: item.corners.let { c ->
                val hint = state.motion
                val dx = hint.vx * gapMs / 1000f
                val dy = hint.vy * gapMs / 1000f
                if (tuning.prediction && geom.realtimeClock && kotlin.math.abs(gapMs) < 250f) c.map { Point(it.x + dx, it.y + dy) } else c
            }
            FrameOutline(aimed.map(toBuffer::map), item.isDocked)
        }

        val crop = frame.cropRect
        val uprightW = if (Math.floorMod(frame.rotationDegrees, 180) == 90) crop.height() else crop.width()
        val bufferPerScreenPx = uprightW.toFloat() / vw
        // With the debug overlay on, in-frame outlines are green so they can be told apart from the Compose ones.
        outlineRenderer.draw(canvas, outlines, overlayStyle, bufferPerScreenPx, if (tuning.debugEnabled) 0xFF00E676.toInt() else null)
        return true
    }

    private val quadPredictor = QuadPredictor { corners, fromMs, toMs -> predictInertial(corners, fromMs, toMs) }

    private fun intrinsics(): Intrinsics? {
        val vw = viewWidth.toFloat()
        val vh = viewHeight.toFloat()
        val rw = lastUprightW
        if (vw <= 0f || vh <= 0f || rw <= 0 || lastBufWidth <= 0f) return null
        val f = lens.focalPx(lastBufWidth, zoomSnapshot.ratio) * (vw / rw)
        return Intrinsics(f, vw / 2f, vh / 2f)
    }

    /** Moves [corners] from the scene as of [fromMs] to the scene as of [toMs] using the gyro; null when not trusted. */
    private fun predictInertial(corners: List<Point>, fromMs: Long, toMs: Long): List<Point>? =
        predictInertialNs(corners, fromMs * 1_000_000L, toMs * 1_000_000L)

    private fun predictInertialNs(corners: List<Point>, fromNs: Long, toNs: Long): List<Point>? {
        if (!_tuning.value.inertial || useFront || calibrator.state != InertialState.Active) return null
        // Read the gyro at the learned offset from the camera clock (see LagSearchCalibrator).
        val lagNs = calibrator.bestOffsetMs * 1_000_000L
        val theta = gyroBuffer.integrate(fromNs + lagNs, toNs + lagNs) ?: return null
        val intr = intrinsics() ?: return null
        val cam = AxisMapping.deviceToCamera(theta, displayRotation)
        return InertialModel.rotateScene(corners, cam, intr, calibrator.gains)
    }

    /**
     * The gyro's estimate of the motion between two frames as a similarity in *downsampled image* pixels (or null when
     * the gyro is not trusted / has no data). Uses the learned time offset and gains.
     */
    private fun gyroMotion(prevNs: Long, tsNs: Long, smallWidth: Int, viewW: Float): Similarity? {
        if (!_tuning.value.inertial || useFront || calibrator.state != InertialState.Active) return null
        val intr = intrinsics() ?: return null
        val lagNs = calibrator.bestOffsetMs * 1_000_000L
        val theta = gyroBuffer.integrate(prevNs + lagNs, tsNs + lagNs) ?: return null
        val cam = AxisMapping.deviceToCamera(theta, displayRotation)
        val g = calibrator.gains
        val gained = doubleArrayOf(cam[0] * g.x, cam[1] * g.y, cam[2] * g.roll)
        val inView = InertialModel.similarityFor(gained, intr) ?: return null
        // view px -> downsampled px: the linear part is unchanged, the translation shrinks by the scale between them.
        val k = viewW / smallWidth
        return Similarity(inView.a, inView.b, inView.tx / k, inView.ty / k)
    }

    /** One frame interval: compare what the gyro says happened with what vision measured. */
    private fun calibrateGyro(prevNs: Long, tsNs: Long, measuredX: Float, measuredY: Float, measuredRoll: Float) {
        val intr = intrinsics() ?: return
        val rotation = displayRotation
        calibrator.update(
            predict = { offsetMs ->
                val shiftNs = offsetMs * 1_000_000L
                gyroBuffer.integrate(prevNs + shiftNs, tsNs + shiftNs)?.let { theta ->
                    InertialModel.centreMotion(AxisMapping.deviceToCamera(theta, rotation), intr)
                }
            },
            measuredX = measuredX, measuredY = measuredY, measuredRoll = measuredRoll,
        )
    }
    @Volatile private var lastRaw: Map<String, List<Point>> = emptyMap()
    @Volatile private var lastAnalysisSize = "-"
    @Volatile private var lastCropText = "-"
    @Volatile private var lastAutoZoomRatio = 0f
    @Volatile private var lastAutoZoomAtMs = 0L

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
            val rowStride = plane.rowStride
            val buffer = plane.buffer
            val needed = rowStride * image.height
            if (planeBuf.size < needed) planeBuf = ByteArray(needed)
            buffer.position(0)
            buffer.get(planeBuf, 0, minOf(buffer.remaining(), planeBuf.size))

            // Capture time: the sensor timestamp when it is on the elapsedRealtime clock (checked by plausibility),
            // otherwise arrival minus an assumed pipeline delay. The frame age is only reported when it is real.
            val arrivalMs = SystemClock.elapsedRealtime()
            val tsNs = image.imageInfo.timestamp
            val ageNs = SystemClock.elapsedRealtimeNanos() - tsNs
            val realtimeClock = ageNs in 0..2_000_000_000L
            val captureMs = if (realtimeClock) tsNs / 1_000_000 else arrivalMs - ASSUMED_PIPELINE_MS
            val frameAgeMs = if (realtimeClock) ageNs / 1_000_000f else null
            val prevNs = prevCaptureNs
            val dtMs = if (prevNs != 0L) (tsNs - prevNs) / 1_000_000f else 0f
            prevCaptureNs = tsNs
            displayRotation = display()?.rotation ?: 0
            lastBufWidth = image.width.toFloat()

            val (rw, rh) = PositionMapper.rotatedSize(crop.width(), crop.height(), rotation)
            lastUprightW = rw
            if (tuning.frameOverlay) {
                val sv = FloatArray(9)
                image.imageInfo.sensorToBufferTransformMatrix.getValues(sv)
                frameGeom = FrameGeom(
                    captureNs = tsNs,
                    viewPerUpright = vw / rw,
                    uprightToAnalysisBuffer = UprightGeometry.uprightToBuffer(rotation, crop.width(), crop.height(), crop.left, crop.top),
                    analysisSensorToBuffer = Affine.fromMatrixValues(sv),
                    realtimeClock = realtimeClock,
                )
            }
            lastAnalysisSize = "${image.width}x${image.height}"
            lastCropText = "crop ${crop.width()}x${crop.height()}+${crop.left}+${crop.top}  rot $rotation"

            // 1) per-frame motion tracking (can be switched off to compare against decode-only positions)
            var downsampleMs = 0f
            var motionMs = 0f
            var motionOk = false
            var gyroFallback = false
            var inliers = 0
            var confidence = 0f
            if (tuning.motionTracking) {
                val tD = System.nanoTime()
                val (sw, sh) = FrameDownsampler.uprightSize(crop.width(), crop.height(), rotation, MOTION_FACTOR)
                val idx = smallIdx xor 1
                if (smallBufs[idx].size < sw * sh) smallBufs[idx] = ByteArray(sw * sh)
                smallIdx = idx
                val cur = FrameDownsampler.downsample(
                    planeBuf, rowStride, crop.left, crop.top, crop.width(), crop.height(), rotation, MOTION_FACTOR, smallBufs[idx],
                )
                downsampleMs = (System.nanoTime() - tD) / 1_000_000f
                val prev = prevSmall
                prevSmall = cur
                // The gyro predicts this frame's motion: it seeds the visual search (so fast moves stay within its
                // range) and stands in for vision when vision fails (blur, flat scene, too large a jump).
                val gyroPrior = if (prev != null && prevNs != 0L && realtimeClock) gyroMotion(prevNs, tsNs, cur.width, vw) else null
                val tM = System.nanoTime()
                val result = if (prev != null && prev.width == cur.width && prev.height == cur.height) {
                    estimator.estimate(prev, cur, gyroPrior)
                } else {
                    null
                }
                motionMs = (System.nanoTime() - tM) / 1_000_000f
                val usedGyro = result == null && gyroPrior != null
                gyroFallback = usedGyro
                val motion = result?.transform ?: gyroPrior
                if (result != null) {
                    motionOk = true
                    inliers = result.inliers
                    confidence = result.confidence
                    // Camera velocity in viewfinder px/s from the image-centre displacement.
                    val cx = cur.width / 2f
                    val cy = cur.height / 2f
                    val (nx, ny) = result.transform.apply(cx, cy)
                    val sx = (nx - cx) * MOTION_FACTOR * (vw / rw)
                    val sy = (ny - cy) * MOTION_FACTOR * (vh / rh)
                    velocity.onShift(sx, sy, dtMs)
                    // Vision is the ground truth only where it is good: calibrate on sharp, well-supported frames and
                    // apply what was learned on the blurred ones where vision gives out.
                    if (tuning.inertial && !useFront && realtimeClock && prevNs != 0L &&
                        result.confidence >= CALIBRATION_MIN_CONFIDENCE && result.inliers >= CALIBRATION_MIN_INLIERS
                    ) {
                        calibrateGyro(prevNs, tsNs, sx, sy, result.transform.rotation)
                    }
                } else {
                    if (usedGyro && gyroPrior != null) {
                        // Keep the velocity estimate alive from the gyro-derived shift.
                        val cx = cur.width / 2f
                        val cy = cur.height / 2f
                        velocity.onShift(
                            (gyroPrior.applyX(cx, cy) - cx) * MOTION_FACTOR * (vw / rw),
                            (gyroPrior.applyY(cx, cy) - cy) * MOTION_FACTOR * (vh / rh),
                            dtMs,
                        )
                    } else {
                        velocity.onFailure()
                    }
                }

                val moved = reckoner.onMotion(motion, arrivalMs)
                if (moved.isNotEmpty()) {
                    val view = moved.mapValues { (_, c) -> PositionMapper.toViewCorners(c, crop.width(), crop.height(), rotation, vw, vh) }
                    val hint = MotionHint(captureMs, velocity.vx, velocity.vy, quadPredictor)
                    _trackerState.value = tracker.onMotion(view, hint, trusted = (result != null && result.confidence >= 0.3f) || usedGyro)
                    if (tuning.debugEnabled) _debugQuads.value = DebugQuads(lastRaw.values.toList(), view.values.toList())
                } else if (tuning.debugEnabled && _debugQuads.value.reckoned.isNotEmpty()) {
                    _debugQuads.value = DebugQuads(lastRaw.values.toList(), emptyList())
                }
            } else {
                prevSmall = null
                velocity.reset()
            }

            // 2) kick off a decode if the decoder is free
            if (decodeBusy.compareAndSet(false, true)) {
                val frame = LumaFrame.copyCrop(
                    planeBuf, rowStride, crop.left, crop.top, crop.width(), crop.height(), rotation, lumaReuse,
                )
                lumaReuse = null
                val token = reckoner.markDecodeStart()
                val pass = plan.passFor(frameIndex++)
                decodeExecutor.execute { decodeAndPublish(frame, token, pass, rw, rh, captureMs) }
            }

            stats.onAnalysis(
                arrivalMs, (System.nanoTime() - t0) / 1_000_000f, downsampleMs, motionMs, motionOk, inliers, confidence, frameAgeMs, gyroFallback,
            )
        } catch (_: Throwable) {
            // A bad frame must never kill the analysis loop.
        } finally {
            image.close()
        }
    }

    private fun decodeAndPublish(frame: LumaFrame, token: Long, pass: DecodePass, uprightW: Int, uprightH: Int, captureMs: Long) {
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
            val vw = viewWidth.toFloat()
            val vh = viewHeight.toFloat()
            if (vw <= 0f || vh <= 0f) return

            val raw = LinkedHashMap<String, List<Point>>()
            val formats = HashMap<String, String>()
            var biggest: Float? = null
            for (r in results) {
                val text = r.text
                if (text.isNullOrEmpty()) continue
                if (r.error != null && r.error?.type != BarcodeReader.ErrorType.NONE) continue
                val p = r.position
                val corners = listOf(p.topLeft, p.topRight, p.bottomRight, p.bottomLeft).map { Point(it.x.toFloat(), it.y.toFloat()) }
                raw.putIfAbsent(text, corners)
                formats.putIfAbsent(text, r.format.name)
                val size = PositionMapper.sizeFraction(corners, uprightW, uprightH)
                if (size > 0f) biggest = maxOf(biggest ?: 0f, size)
            }

            val now = SystemClock.elapsedRealtime()
            // Carry results forward through the motion since this frame was captured.
            val advanced = reckoner.onDecoded(token, raw, now)
            val resync = reckoner.lastResyncError
            if (resync >= 0f) stats.onResync(now, resync * (vw / uprightW))
            val detections = raw.keys.map { text ->
                val c = advanced[text] ?: raw.getValue(text)
                // `advanced` is in full-res upright crop space, same as zxing's positions.
                Detection(text, formats.getValue(text), PositionMapper.scaleToView(c, uprightW, uprightH, vw, vh))
            }
            lastRaw = raw.mapValues { (_, c) -> PositionMapper.scaleToView(c, uprightW, uprightH, vw, vh) }
            _trackerState.value = tracker.onFrame(Frame(vw, vh, detections))
            applyAutoZoom(biggest)
            stats.onDecode(now, decodeMs, (now - captureMs).toFloat())
            lumaReuse = frame.data
        } catch (_: Throwable) {
            // keep decoding
        } finally {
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
        val base = DebugStats(
            decodePath = when {
                !selfTestDone -> "pending"
                decoder.useRgbaFallback -> "RGBA fallback"
                else -> "A8 luma"
            },
            analysisResolution = lastAnalysisSize,
            cropAndRotation = lastCropText,
            viewSize = "${viewWidth}x$viewHeight",
            zoomRatio = z.ratio,
            lastAutoZoom = if (lastAutoZoomAtMs == 0L) "-" else "%.2fx %.1fs ago".format(lastAutoZoomRatio, (now - lastAutoZoomAtMs) / 1000f),
            trackedCodes = t.overlays.size,
            phase = t.phase.name,
            velocityX = velocity.vx,
            velocityY = velocity.vy,
            inertialState = when {
                !tuning.inertial -> "off"
                useFront -> "off (front camera)"
                !gyro.available -> "no gyroscope"
                else -> calibrator.state.name.lowercase()
            },
            gyroGainX = calibrator.gains.x,
            gyroGainY = calibrator.gains.y,
            gyroGainRoll = calibrator.gains.roll,
            gyroHz = gyroBuffer.rateHz(),
            gyroLagMs = calibrator.bestOffsetMs.toFloat(),
            gyroCorrX = calibrator.corrX,
            gyroCorrY = calibrator.corrY,
            gyroRawGainX = calibrator.rawGainX,
            gyroRawGainY = calibrator.rawGainY,
            focalPx = intrinsics()?.focalPx ?: 0f,
            focalSource = lens.source,
            fpsRange = fpsRangeText,
        )
        val snap = stats.snapshot(now, base)
        val age = if (snap.frameAgeKnown) snap.frameAgeMsAvg else ASSUMED_PIPELINE_MS.toFloat()
        _debugStats.value = snap.copy(appliedLeadMs = if (tuning.prediction) age + tuning.leadMs else 0f)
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
        const val CALIBRATION_MIN_CONFIDENCE = 0.75f
        const val CALIBRATION_MIN_INLIERS = 10

        /** Assumed capture -> analyzer delay when the sensor clock is not comparable with elapsedRealtime. */
        const val ASSUMED_PIPELINE_MS = 60L

        /** Motion is estimated on a 1/4-scale upright luminance image (480x270 for a 1080p frame). */
        const val MOTION_FACTOR = 4
    }
}
