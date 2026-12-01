package io.github.lucacraft89.mira.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.Rational
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.camera.core.Camera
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import io.github.lucacraft89.mira.core.scanner.decode.PositionMapper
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

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)
    override val surfaceRequest: StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()

    @Volatile private var viewWidth = 0
    @Volatile private var viewHeight = 0
    private var owner: LifecycleOwner? = null
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var useFront = false
    private var released = false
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
        if (tickJob == null) {
            tickJob = scope.launch {
                while (true) {
                    delay(TICK_MS)
                    _trackerState.value = tracker.onTick()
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
        analysisExecutor.shutdown()
        analysisExecutor.awaitTermination(500, TimeUnit.MILLISECONDS)
        _surfaceRequest.value = null
    }

    private fun display(): Display? =
        ContextCompat.getSystemService(context, DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

    private fun bindIfReady() {
        val provider = provider ?: return
        val owner = owner ?: return
        if (viewWidth <= 0 || viewHeight <= 0 || released) return

        val rotation = display()?.rotation ?: Surface.ROTATION_0
        val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

        val preview = Preview.Builder().setTargetRotation(rotation).build().also {
            it.setSurfaceProvider(mainExecutor) { request -> _surfaceRequest.value = request }
        }
        val analysis = ImageAnalysis.Builder()
            .setTargetRotation(rotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .build()
            .also { it.setAnalyzer(analysisExecutor, ::analyze) }

        val viewPort = ViewPort.Builder(Rational(viewWidth, viewHeight), rotation)
            .setScaleType(ViewPort.FILL_CENTER)
            .build()
        val group = UseCaseGroup.Builder().setViewPort(viewPort).addUseCase(preview).addUseCase(analysis).build()

        try {
            detachObservers()
            provider.unbindAll()
            val cam = provider.bindToLifecycle(owner, selector, group)
            camera = cam
            attachObservers(cam, owner, provider)
        } catch (e: Exception) {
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

    private fun analyze(image: ImageProxy) {
        try {
            val pass = plan.passFor(frameIndex++)
            reader.options = BarcodeReader.Options(
                tryHarder = true,
                tryDownscale = pass.tryDownscale,
                tryInvert = pass.tryInvert,
                tryRotate = pass.tryRotate,
                returnErrors = true,
                textMode = BarcodeReader.TextMode.PLAIN,
            )
            val results = reader.read(image)

            val crop = image.cropRect
            val rotation = image.imageInfo.rotationDegrees
            val (rw, rh) = PositionMapper.rotatedSize(crop.width(), crop.height(), rotation)
            val vw = viewWidth.toFloat()
            val vh = viewHeight.toFloat()
            if (vw <= 0f || vh <= 0f) return

            val detections = ArrayList<Detection>(results.size)
            var biggest: Float? = null
            for (r in results) {
                val p = r.position
                val raw = listOf(p.topLeft, p.topRight, p.bottomRight, p.bottomLeft).map { Point(it.x.toFloat(), it.y.toFloat()) }
                val size = PositionMapper.sizeFraction(raw, rw, rh)
                if (size > 0f) biggest = maxOf(biggest ?: 0f, size)
                val text = r.text
                if (r.error != null && r.error?.type != BarcodeReader.ErrorType.NONE) continue
                if (text.isNullOrEmpty()) continue
                detections += Detection(
                    text = text,
                    format = r.format.name,
                    corners = PositionMapper.toViewCorners(raw, crop.width(), crop.height(), rotation, vw, vh),
                )
            }

            _trackerState.value = tracker.onFrame(Frame(vw, vh, detections))
            applyAutoZoom(biggest)
        } catch (_: Throwable) {
            // A bad frame must never kill the analysis loop.
        } finally {
            image.close()
        }
    }

    private fun applyAutoZoom(sizeFraction: Float?) {
        val z = zoomSnapshot
        val next = autoZoom.update(SystemClock.elapsedRealtime(), sizeFraction, z.ratio, z.min, z.max) ?: return
        camera?.cameraControl?.setZoomRatio(next)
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
            .mapNotNull { r -> r.text?.takeIf { it.isNotEmpty() }?.let { DecodedCode(it, r.format.name) } }
            .distinctBy { it.text }
    }

    private companion object {
        const val TICK_MS = 100L
    }
}
