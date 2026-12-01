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
) : ViewModel() {

    private val _controller = MutableStateFlow<ScannerController?>(null)
    val controller: StateFlow<ScannerController?> = _controller

    private val gallery = MutableStateFlow<GallerySelection?>(null)
    private val eventFilter = ScanEventFilter()
    private val effectChannel = Channel<ScanEffect>(Channel.BUFFERED)
    val effects: Flow<ScanEffect> = effectChannel.receiveAsFlow()

    private var cachedKey: DockedCode? = null
    private var cachedModel: DockUiModel? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<ScanUiState> = _controller
        .flatMapLatest { c ->
            if (c == null) flowOf(ScanUiState())
            else combine(c.trackerState, c.cameraState, gallery) { t, cam, g ->
                val shown = g?.current ?: t.docked
                ScanUiState(
                    phase = t.phase,
                    overlays = t.overlays,
                    dock = shown?.let { dockModel(it) },
                    fromGallery = g != null,
                    galleryPosition = g?.takeIf { it.codes.size > 1 }?.let { it.index + 1 to it.codes.size },
                    camera = cam,
                    events = t.events,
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

    fun acquire(): ScannerController {
        _controller.value?.let { return it }
        return controllerFactory().also { _controller.value = it }
    }

    fun release() {
        val c = _controller.value ?: return
        _controller.value = null
        gallery.value = null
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
                    gallery.value = null
                    if (settings.hapticsEnabled) effectChannel.trySend(ScanEffect.Haptic)
                    reportScan(e.code)
                }
                is ScanEvent.FidoHandoff -> effectChannel.trySend(ScanEffect.Fido(e.text))
                is ScanEvent.DockSwap -> Unit
            }
        }
        c.consumeEvents(eventFilter.lastHandledId)
    }

    fun dismiss() {
        if (gallery.value != null) gallery.value = null else _controller.value?.dismiss()
    }

    fun cycleGallery() {
        gallery.value = gallery.value?.next()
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
            bitmap.recycle()
            if (codes.isEmpty()) {
                effectChannel.trySend(ScanEffect.Message(ScanMessage.NO_CODE_IN_IMAGE))
                return@launch
            }
            val docked = codes.map { DockedCode(it.text, it.format) }
            // Passkey payloads never reach the dock or history, same as the live path.
            val (fido, normal) = docked.partition { ContentParser.parse(it.text, it.format) is io.github.lucacraft89.mira.core.parser.Passkey }
            fido.firstOrNull()?.let { effectChannel.trySend(ScanEffect.Fido(it.text)) }
            if (normal.isNotEmpty()) {
                gallery.value = GallerySelection(normal)
                normal.forEach(::reportScan)
            }
        }
    }

    private fun reportScan(code: DockedCode) {
        val content = ContentParser.parse(code.text, code.format)
        if (content.shouldPersistToHistory) sink.onNewScan(code)
    }

    override fun onCleared() {
        release()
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
