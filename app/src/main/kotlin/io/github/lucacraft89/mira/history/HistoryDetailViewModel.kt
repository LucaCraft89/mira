// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.scan.DockModels
import io.github.lucacraft89.mira.scan.DockUiModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface HistoryDetailState {
    data object Loading : HistoryDetailState

    /** Deleted elsewhere, or the store is locked. */
    data object NotFound : HistoryDetailState

    data class Loaded(val entry: HistoryEntry, val dock: DockUiModel) : HistoryDetailState {
        /** The name shown at the top: the user's title, else the dock title (Wi-Fi: SSID, URL: domain). */
        val displayTitle: String get() = entry.title?.takeIf { it.isNotBlank() } ?: dock.title
    }
}

/** State and edits for one saved code. The store has no single-entry flow, so every edit reloads the entry. */
class HistoryDetailViewModel(
    private val store: HistoryStore,
    private val id: Long,
) : ViewModel() {
    private val _state = MutableStateFlow<HistoryDetailState>(HistoryDetailState.Loading)
    val state: StateFlow<HistoryDetailState> = _state

    init {
        reload()
    }

    fun reload() {
        viewModelScope.launch {
            val entry = try {
                store.entry(id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _state.value = if (entry == null) HistoryDetailState.NotFound else HistoryDetailState.Loaded(entry, dockFor(entry))
        }
    }

    fun setPinned(pinned: Boolean) = edit { store.setPinned(id, pinned) }

    /** Blank clears the custom name. */
    fun rename(title: String) = edit { store.rename(id, title.trim().ifEmpty { null }) }

    fun saveNotes(notes: String) = edit { store.setNotes(id, notes.trim().ifEmpty { null }) }

    fun delete(onDone: () -> Unit) {
        viewModelScope.launch {
            try {
                store.delete(id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            }
            onDone()
        }
    }

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // refused (e.g. locked meanwhile): reload shows the truth
            }
            reload()
        }
    }

    private fun dockFor(entry: HistoryEntry): DockUiModel =
        DockModels.build(ContentParser.parse(entry.text, entry.format))

    class Factory(private val store: HistoryStore, private val id: Long) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(HistoryDetailViewModel::class.java)) { "Unknown ViewModel $modelClass" }
            return HistoryDetailViewModel(store, id) as T
        }
    }
}
