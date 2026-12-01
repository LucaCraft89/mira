// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.lucacraft89.mira.core.qrgen.QrDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State holder for the Create and share-in screens. Plain class (no ViewModel) so several
 * instances can coexist; the screens `remember` it. Call [run] from a `LaunchedEffect`.
 */
@Stable
class CreateController(
    initial: CreateDraft,
    private val scope: CoroutineScope,
    private val decoder: QrDecoder,
    private val presetStore: PresetStore,
) {
    var draft by mutableStateOf(initial)
        private set

    /** Result of building [draft]; recomputed off the main thread after every edit. */
    var outcome: BuildOutcome by mutableStateOf(DraftBuilder.build(initial))
        private set

    var guard: GuardUiState by mutableStateOf(GuardPolicy.immediateState(outcome))
        private set

    /** The picked logo image, if any. Not part of [draft] (bitmaps are not data). */
    var logo: Bitmap? by mutableStateOf(null)
        private set

    /** Show "required" errors (after a failed save attempt). */
    var showRequired by mutableStateOf(false)

    val presets: StateFlow<List<StylePreset>> = presetStore.presets
        .catch { emit(emptyList()) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    fun post(message: UiMessage) { messageChannel.trySend(message) }

    fun edit(transform: (CreateDraft) -> CreateDraft) { draft = transform(draft) }

    fun applyLogo(bitmap: Bitmap?) {
        logo = bitmap
        draft = draft.copy(
            logo = bitmap?.let { b ->
                val old = draft.logo
                LogoDraft(
                    aspect = b.width.toFloat() / b.height.coerceAtLeast(1),
                    size = old?.size ?: LogoDraft().size,
                    padding = old?.padding ?: LogoDraft().padding,
                )
            },
        )
    }

    fun applyPreset(p: StylePreset) = edit { it.withStyle(p.style) }

    fun savePreset(name: String) {
        scope.launch {
            val saved = try { presetStore.save(name, draft.toStyle()) } catch (e: Exception) { null }
            post(UiMessage(if (saved == null) CreateMessage.PRESET_NAME_REQUIRED else CreateMessage.PRESET_SAVED))
        }
    }

    fun deletePreset(id: String) {
        scope.launch { try { presetStore.delete(id) } catch (_: Exception) { } }
    }

    /** The current build result when it is valid. */
    val ready: BuildOutcome.Ready? get() = outcome as? BuildOutcome.Ready

    fun exportSource(): ExportSource? = ready?.let {
        ExportSource(it, logo, FormValidator.nameHint(it.type, draft.form))
    }

    /** Runs the build and guard pipelines until cancelled. */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    suspend fun run() = coroutineScope {
        launch {
            snapshotFlow { draft }
                .distinctUntilChanged()
                .mapLatest { d -> withContext(Dispatchers.Default) { DraftBuilder.build(d) } }
                .collect { outcome = it }
        }
        launch {
            snapshotFlow { outcome }
                .distinctUntilChanged()
                .onEach { guard = GuardPolicy.immediateState(it) }
                .debounce(GuardPolicy.DEBOUNCE_MS)
                .filterIsInstance<BuildOutcome.Ready>()
                .mapLatest { r -> withContext(Dispatchers.Default) { GuardPolicy.run(r, decoder) } }
                .collect { guard = it }
        }
    }
}
