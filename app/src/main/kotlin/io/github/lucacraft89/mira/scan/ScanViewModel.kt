// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.parser.JvmSpoofDetector
import io.github.lucacraft89.mira.core.parser.SpoofDetector
import io.github.lucacraft89.mira.core.scanner.CameraUiState
import io.github.lucacraft89.mira.core.scanner.ScannerController
import io.github.lucacraft89.mira.core.scanner.createScannerController
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import io.github.lucacraft89.mira.core.scanner.tracker.ScanEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the scanner screen renders. */
data class ScanUiState(
    val phase: OverlayPhase = OverlayPhase.Idle,
    val overlays: List<OverlayItem> = emptyList(),
    val dock: DockUiModel? = null,
    /** True while the dock shows a gallery result instead of a live code. */
    val fromGallery: Boolean = false,
    /** "2 / 3" style position when a gallery image contained several codes; null otherwise. */
    val galleryPosition: Pair<Int, Int>? = null,
    val camera: CameraUiState = CameraUiState(),
    val events: List<ScanEvent> = emptyList(),
    /** Non-null while a picked image is shown instead of the camera. */
    val galleryImage: GalleryImageUi? = null,
    /** Camera velocity for extrapolating outlines to display time. */
    val motion: io.github.lucacraft89.mira.core.scanner.debug.MotionHint = io.github.lucacraft89.mira.core.scanner.debug.MotionHint.NONE,
    val tuning: io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning = io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning(),
    /** Non-null while batch mode is on (even when still empty). */
    val batch: BatchState? = null,
)

/** The picked image with its codes as overlays in *image* pixels (the UI maps them onto the displayed image). */
class GalleryImageUi(
    val bitmap: Bitmap,
    val width: Int,
    val height: Int,
    val overlays: List<io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem>,
)

/** One-shot UI effects for the screen. */
sealed interface ScanEffect {
    data object Haptic : ScanEffect
    data class Fido(val text: String) : ScanEffect
    data class Message(val message: ScanMessage) : ScanEffect
}

fun interface ImageLoader {
    suspend fun load(uri: Uri): Bitmap?
}

/** Decodes a picked image off the main thread, downscaled so a 48 MP photo cannot blow the heap. */
class AndroidImageLoader(private val context: Context, private val maxSide: Int = 2560) : ImageLoader {
    override suspend fun load(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (w, h) = downscaledSize(info.size.width, info.size.height, maxSide)
                decoder.setTargetSize(w, h)
            }
        }.getOrNull()
    }
}

/**
 * Plain ViewModel, no DI. The [ScannerController] lives only while the screen is composed
 * ([acquire] / [release]); the back stack keeps this ViewModel alive in between.
 */
class ScanViewModel(
    private val controllerFactory: () -> ScannerController,
    val settings: SettingsReader,
    private val sink: ScanSink = ScanSink.NoOp,
    private val imageLoader: ImageLoader,
    private val spoof: SpoofDetector = SpoofDetector.None,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _controller = MutableStateFlow<ScannerController?>(null)
    val controller: StateFlow<ScannerController?> = _controller

    private val gallery = MutableStateFlow<GallerySelection?>(null)
    private val eventFilter = ScanEventFilter()
    private var galleryBitmap: Bitmap? = null
    private val reportedFromGallery = HashSet<String>()
    private val effectChannel = Channel<ScanEffect>(Channel.BUFFERED)
    val effects: Flow<ScanEffect> = effectChannel.receiveAsFlow()

    // --- batch mode ---------------------------------------------------------------------------------------
    private val batchSession = BatchSession()
    private val _batch = MutableStateFlow<BatchState?>(null)
    val batch: StateFlow<BatchState?> = _batch
    private var batchJob: kotlinx.coroutines.Job? = null

    private var cachedKey: DockedCode? = null
    private var cachedModel: DockUiModel? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<ScanUiState> = _controller
        .flatMapLatest { c ->
            if (c == null) _batch.map { ScanUiState(batch = it) }
            else combine(c.trackerState, c.cameraState, gallery, c.tuning, _batch) { t, cam, g, tun, batch ->
                val shown = g?.current ?: t.docked
                ScanUiState(
                    phase = t.phase,
                    overlays = t.overlays,
                    dock = shown?.let { dockModel(it) },
                    fromGallery = g != null,
                    galleryPosition = g?.takeIf { it.codes.size > 1 }?.let { it.index + 1 to it.codes.size },
                    camera = cam,
                    events = t.events,
                    galleryImage = galleryUi(g),
                    motion = t.motion,
                    tuning = tun,
                    batch = batch,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ScanUiState())

    private fun dockModel(code: DockedCode): DockUiModel {
        if (code == cachedKey) cachedModel?.let { return it }
        return DockModels.build(code, spoof).also {
            cachedKey = code
            cachedModel = it
        }
    }

    private fun galleryUi(g: GallerySelection?): GalleryImageUi? {
        val bmp = galleryBitmap ?: return null
        if (g == null || g.corners.size != g.codes.size) return null
        val overlays = g.codes.mapIndexed { i, c ->
            io.github.lucacraft89.mira.core.scanner.tracker.OverlayItem(c.text, c.text, c.format, g.corners[i], isDocked = i == g.index)
        }
        return GalleryImageUi(bmp, g.imageWidth, g.imageHeight, overlays)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val debugStats: StateFlow<io.github.lucacraft89.mira.core.scanner.debug.DebugStats> = _controller
        .flatMapLatest { it?.debugStats ?: flowOf(io.github.lucacraft89.mira.core.scanner.debug.DebugStats()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), io.github.lucacraft89.mira.core.scanner.debug.DebugStats())

    @OptIn(ExperimentalCoroutinesApi::class)
    val debugQuads: StateFlow<io.github.lucacraft89.mira.core.scanner.debug.DebugQuads> = _controller
        .flatMapLatest { it?.debugQuads ?: flowOf(io.github.lucacraft89.mira.core.scanner.debug.DebugQuads()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), io.github.lucacraft89.mira.core.scanner.debug.DebugQuads())

    /** Debug overlay changed a knob: apply it to the live pipeline and persist it. */
    fun setTuning(tuning: io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning) {
        _controller.value?.setTuning(tuning)
        settings.onTuningChanged(tuning)
    }

    fun acquire(): ScannerController {
        _controller.value?.let { return it }
        // A fresh controller has a fresh tracker whose event ids restart at 1.
        eventFilter.reset()
        return controllerFactory().also {
            it.setTuning(settings.trackingTuning)
            _controller.value = it
        }
    }

    fun release() {
        val c = _controller.value ?: return
        _controller.value = null
        gallery.value = null
        galleryBitmap = null
        reportedFromGallery.clear()
        eventFilter.reset()
        c.release()
    }

    /** Called with the current tracker events; handles each exactly once, then acknowledges them. */
    fun handleEvents(events: List<ScanEvent>) {
        val c = _controller.value ?: return
        val fresh = eventFilter.accept(events)
        if (fresh.isEmpty()) return
        for (e in fresh) {
            when (e) {
                is ScanEvent.NewCode -> {
                    closeGallery()
                    // Batch mode ticks and records the codes it collects itself, so the dock's first-code path stays quiet.
                    if (_batch.value == null) {
                        if (settings.hapticsEnabled) effectChannel.trySend(ScanEffect.Haptic)
                        reportScan(e.code)
                    }
                }
                is ScanEvent.FidoHandoff -> effectChannel.trySend(ScanEffect.Fido(e.text))
                is ScanEvent.DockSwap -> Unit
            }
        }
        c.consumeEvents(eventFilter.lastHandledId)
    }

    // --- batch mode ---------------------------------------------------------------------------------------

    /** Switch between single-code and batch scanning. Turning it off discards the collected list. */
    fun setBatchMode(on: Boolean) {
        if (on == (_batch.value != null)) return
        batchJob?.cancel()
        batchJob = null
        if (!on) {
            batchSession.clear()
            _batch.value = null
            return
        }
        _batch.value = batchSession.state
        // Polled rather than collected: a perfectly still phone publishes identical outlines, but the dwell timer
        // inside the session must keep running.
        batchJob = viewModelScope.launch {
            while (isActive) {
                delay(BATCH_POLL_MS)
                if (gallery.value == null) feedBatch(_controller.value?.trackerState?.value?.overlays.orEmpty())
            }
        }
    }

    internal fun feedBatch(overlays: List<OverlayItem>) {
        if (_batch.value == null) return
        val changes = batchSession.onVisible(
            codes = overlays.map { DockedCode(it.text, it.format) },
            nowMs = wallClockMs(),
            accept = { ContentParser.parse(it.text, it.format).shouldPersistToHistory },
        )
        if (changes.isEmpty()) return
        _batch.value = batchSession.state
        if (settings.hapticsEnabled) effectChannel.trySend(ScanEffect.Haptic)
        // Saved like any scan (encrypted history), which also keeps the list if the app is killed mid-batch.
        changes.filter { it.isNew }.forEach { reportScan(it.entry.code) }
    }

    fun removeFromBatch(text: String) {
        batchSession.remove(text)
        if (_batch.value != null) _batch.value = batchSession.state
    }

    fun clearBatch() {
        batchSession.clear()
        if (_batch.value != null) _batch.value = batchSession.state
    }

    fun setBatchCountRepeats(on: Boolean) {
        batchSession.setCountRepeats(on)
        if (_batch.value != null) _batch.value = batchSession.state
    }

    fun dismiss() {
        if (gallery.value != null) closeGallery() else _controller.value?.dismiss()
    }

    /** Leave the picked-image view and bring the live camera back. */
    fun closeGallery() {
        if (gallery.value == null && galleryBitmap == null) return
        gallery.value = null
        galleryBitmap = null // not recycled: Compose may still be drawing it for a frame
        reportedFromGallery.clear()
        _controller.value?.setPaused(false)
    }

    /** Tap on a label (or on the code itself in the picked image): pick that code for the dock. */
    fun onLabelTapped(id: String) {
        val g = gallery.value
        if (g == null) {
            _controller.value?.onLabelTapped(id)
            return
        }
        val next = g.select(id)
        gallery.value = next
        reportGalleryCode(next.current)
    }

    private fun reportGalleryCode(code: DockedCode) {
        if (reportedFromGallery.add(code.text)) reportScan(code)
    }

    fun cycleGallery() {
        val next = gallery.value?.next() ?: return
        gallery.value = next
        reportGalleryCode(next.current)
    }

    fun onImagePicked(uri: Uri?) {
        if (uri == null) return
        // Decoding a still needs no camera: create the controller on demand (e.g. for an image shared into Mira).
        val c = _controller.value ?: acquire()
        viewModelScope.launch {
            val bitmap = imageLoader.load(uri)
            if (bitmap == null) {
                effectChannel.trySend(ScanEffect.Message(ScanMessage.IMAGE_FAILED))
                return@launch
            }
            val codes = runCatching { c.decodeImage(bitmap) }.getOrDefault(emptyList())
            if (codes.isEmpty()) {
                bitmap.recycle()
                effectChannel.trySend(ScanEffect.Message(ScanMessage.NO_CODE_IN_IMAGE))
                return@launch
            }
            // Passkey payloads never reach the dock or history, same as the live path.
            val (fido, normal) = codes.partition { ContentParser.parse(it.text, it.format) is io.github.lucacraft89.mira.core.parser.Passkey }
            fido.firstOrNull()?.let { effectChannel.trySend(ScanEffect.Fido(it.text)) }
            if (normal.isNotEmpty()) {
                val quads = normal.map { it.corners ?: fullImageQuad(bitmap.width, bitmap.height) }
                val selection = GallerySelection(
                    codes = normal.map { DockedCode(it.text, it.format) },
                    corners = quads,
                    imageWidth = bitmap.width,
                    imageHeight = bitmap.height,
                )
                // Show the picture instead of the camera; the bitmap lives until the gallery is closed.
                galleryBitmap = bitmap
                reportedFromGallery.clear()
                gallery.value = selection
                c.setPaused(true)
                reportGalleryCode(selection.current)
            } else {
                bitmap.recycle()
            }
        }
    }

    private fun reportScan(code: DockedCode) {
        val content = ContentParser.parse(code.text, code.format)
        if (content.shouldPersistToHistory) sink.onNewScan(code)
    }

    override fun onCleared() {
        batchJob?.cancel()
        release()
    }

    private companion object {
        const val BATCH_POLL_MS = 100L
    }

    class Factory(
        context: Context,
        private val settings: SettingsReader,
        private val sink: ScanSink = ScanSink.NoOp,
    ) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
            ScanViewModel(
                controllerFactory = { createScannerController(appContext) },
                settings = settings,
                sink = sink,
                imageLoader = AndroidImageLoader(appContext),
                spoof = JvmSpoofDetector,
            ) as T
    }
}

/** Fallback highlight when a decoder gave no position: a quad around the middle of the image. */
private fun fullImageQuad(w: Int, h: Int): List<io.github.lucacraft89.mira.core.scanner.tracker.Point> {
    val x0 = w * 0.3f; val x1 = w * 0.7f; val y0 = h * 0.3f; val y1 = h * 0.7f
    return listOf(
        io.github.lucacraft89.mira.core.scanner.tracker.Point(x0, y0), io.github.lucacraft89.mira.core.scanner.tracker.Point(x1, y0),
        io.github.lucacraft89.mira.core.scanner.tracker.Point(x1, y1), io.github.lucacraft89.mira.core.scanner.tracker.Point(x0, y1),
    )
}
