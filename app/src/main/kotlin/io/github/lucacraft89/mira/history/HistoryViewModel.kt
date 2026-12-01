// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.LockState
import io.github.lucacraft89.mira.history.SearchQuery.debounced
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import javax.crypto.Cipher

/** What the list screen renders. */
data class HistoryListState(
    /** The normalised query the list is currently filtered by (not the text in the field, which is debounced). */
    val query: String = "",
    val sections: List<HistorySection> = emptyList(),
    /** False until the store delivered its first list. */
    val loaded: Boolean = false,
) {
    val isEmpty: Boolean get() = sections.isEmpty()
    val isSearching: Boolean get() = query.isNotEmpty()
}

/** Outcome of asking the store to start an unlock. */
sealed interface UnlockStep {
    /** Show a BiometricPrompt for [cipher]. */
    data class Prompt(val cipher: Cipher) : UnlockStep

    /** The store needs no authentication (lock off or already unlocked): just show the list. */
    data object NotNeeded : UnlockStep

    data object Failed : UnlockStep
}

/**
 * Plain ViewModel, no DI. Owns the lock gate, the search field, swipe-to-delete with undo and clear-all.
 * Code against [HistoryStore] only: the real implementation lives in core:data.
 */
class HistoryViewModel(
    val store: HistoryStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val debounceMs: Long = SearchQuery.DEBOUNCE_MS,
    private val rowDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    val lockState: StateFlow<LockState> = store.lockState
    val lockEnabled: StateFlow<Boolean> = store.lockEnabled

    // --- lock gate ----------------------------------------------------------------------------------------

    /** Set when the store said no authentication is needed although it reports Locked. Reset on every lock change. */
    private val bypass = MutableStateFlow(false)

    /** True when the list may be shown (unlocked, or the lock is off). */
    val accessible: StateFlow<Boolean> = combine(store.lockState, store.lockEnabled, bypass) { s, enabled, b ->
        isAccessible(s, enabled, b)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        isAccessible(store.lockState.value, store.lockEnabled.value, bypassed = false),
    )

    private val _unlockError = MutableStateFlow<UnlockError?>(null)
    val unlockError: StateFlow<UnlockError?> = _unlockError

    init {
        viewModelScope.launch { store.lockState.collect { bypass.value = false } }
    }

    fun beginUnlock(): UnlockStep {
        _unlockError.value = null
        return try {
            val cipher = store.beginUnlock()
            if (cipher == null) {
                bypass.value = true
                UnlockStep.NotNeeded
            } else UnlockStep.Prompt(cipher)
        } catch (e: Exception) {
            // e.g. KeyPermanentlyInvalidatedException: the store decides how to recover.
            _unlockError.value = UnlockError.FAILED
            UnlockStep.Failed
        }
    }

    fun finishUnlock(authorisedCipher: Cipher) {
        viewModelScope.launch {
            try {
                store.finishUnlock(authorisedCipher)
            } catch (e: Exception) {
                _unlockError.value = UnlockError.FAILED
            }
        }
    }

    fun onUnlockError(error: UnlockError) {
        _unlockError.value = if (error == UnlockError.CANCELLED) null else error
    }

    // --- search + list ------------------------------------------------------------------------------------

    private val rawQuery = MutableStateFlow("")

    /** The text in the search field (immediate, not debounced). */
    val queryText: StateFlow<String> = rawQuery

    fun onQueryChange(text: String) {
        rawQuery.value = text.take(SearchQuery.MAX_LENGTH * 2)
    }

    private val undo = MutableStateFlow(DeleteUndoState())

    @OptIn(ExperimentalCoroutinesApi::class)
    val list: StateFlow<HistoryListState> = run {
        val queries = debounced(rawQuery, debounceMs)
        val entries: Flow<Pair<String, List<HistoryEntry>>> =
            combine(queries, accessible) { q, ok -> q to ok }.flatMapLatest { (q, ok) ->
                if (ok) store.entries(q).map { q to it } else flowOf(q to emptyList())
            }
        combine(entries, undo) { (q, list), u ->
            val z = zone()
            val rows = list.filter { it.id != u.pendingId }.map { HistoryRows.build(it, z) }
            HistoryListState(query = q, sections = HistoryGrouping.group(rows, z), loaded = true)
        }.flowOn(rowDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryListState())
    }

    /** Wall clock for relative labels; the UI re-reads it periodically. */
    fun now(): Long = clock()

    fun zoneId(): ZoneId = zone()

    // --- row actions --------------------------------------------------------------------------------------

    fun setPinned(id: Long, pinned: Boolean) {
        viewModelScope.launch { runCatchingStore { store.setPinned(id, pinned) } }
    }

    /** Hides the row now and deletes it for real when [commitDelete] is called (after the undo window). */
    fun requestDelete(id: Long) {
        val step = undo.value.begin(id)
        undo.value = step.state
        step.commitId?.let(::deleteNow)
    }

    fun undoDelete(id: Long) {
        undo.update { it.undo(id) }
    }

    fun commitDelete(id: Long) {
        val step = undo.value.commit(id)
        undo.value = step.state
        step.commitId?.let(::deleteNow)
    }

    /** Call when the screen goes away so a pending swipe-delete is not lost. */
    fun commitPendingDelete() {
        val step = undo.value.commitAny()
        undo.value = step.state
        step.commitId?.let(::deleteNow)
    }

    fun clearAll() {
        // A pending swipe-delete is covered by clearAll anyway.
        undo.value = DeleteUndoState()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { runCatchingStore { store.clearAll() } }
        }
    }

    private fun deleteNow(id: Long) {
        // Not cancellable: the screen may be leaving while the delete is committed.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { runCatchingStore { store.delete(id) } }
        }
    }

    private suspend inline fun runCatchingStore(block: () -> Unit) {
        // The store can refuse while locked; a refused write must not crash the UI.
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // ignored on purpose
        }
    }

    override fun onCleared() {
        commitPendingDelete()
    }

    companion object {
        /** The list may be shown when unlocked, when the lock is off, or when the store said no auth is needed. */
        fun isAccessible(state: LockState, lockEnabled: Boolean, bypassed: Boolean): Boolean =
            state == LockState.Unlocked || !lockEnabled || bypassed
    }

    class Factory(private val store: HistoryStore) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(HistoryViewModel::class.java)) { "Unknown ViewModel $modelClass" }
            return HistoryViewModel(store) as T
        }
    }
}
