// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.ImportResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

/** Opens SAF documents. Strings are `Uri.toString()` so the ViewModel stays testable without Android. */
interface TransferIo {
    fun openOutput(uri: String): OutputStream?
    fun openInput(uri: String): InputStream?
}

class ContentResolverTransferIo(private val context: Context) : TransferIo {
    override fun openOutput(uri: String): OutputStream? =
        runCatching { context.contentResolver.openOutputStream(Uri.parse(uri), "wt") }.getOrNull()

    override fun openInput(uri: String): InputStream? =
        runCatching { context.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull()
}

/** What the export/import UI should currently show. */
sealed interface TransferUi {
    data object Idle : TransferUi

    /** Password + confirm dialog for an encrypted export. */
    data object AskExportPassword : TransferUi

    /** "Unencrypted, contains Wi-Fi passwords" warning dialog. */
    data class AskPlainWarning(val csv: Boolean = false) : TransferUi

    /** The UI should launch the system "create document" picker now, then report back. */
    data class LaunchExportPicker(val plain: Boolean, val csv: Boolean = false) : TransferUi

    data class AwaitingExportTarget(val plain: Boolean, val csv: Boolean = false) : TransferUi

    /** The UI should launch the system "open document" picker now. */
    data object LaunchImportPicker : TransferUi
    data object AwaitingImportSource : TransferUi

    /** The chosen backup is encrypted; [wrong] after a failed attempt. */
    data class AskImportPassword(val wrong: Boolean) : TransferUi

    data object Working : TransferUi
}

/** One-shot outcomes, shown as snackbar / result dialog. */
sealed interface TransferEvent {
    data class ExportDone(val plain: Boolean, val csv: Boolean = false) : TransferEvent
    data object ExportFailed : TransferEvent
    data class ImportFinished(val result: ImportResult) : TransferEvent

    /** The file could not be opened or read. */
    data object ImportUnreadable : TransferEvent
}

/**
 * Export / import of the history (SPEC section 4). Reachable from Settings later: create it with [Factory] and
 * either use [HistoryTransferSection] / [rememberHistoryTransfer], or drive it yourself:
 * [startExport], [startExportPlain], [startImport] and the dialog callbacks.
 */
class HistoryTransferViewModel(
    private val store: HistoryStore,
    private val io: () -> TransferIo,
) : ViewModel() {
    private val _ui = MutableStateFlow<TransferUi>(TransferUi.Idle)
    val ui: StateFlow<TransferUi> = _ui

    private val _events = Channel<TransferEvent>(Channel.BUFFERED)
    val events: Flow<TransferEvent> = _events.receiveAsFlow()

    private var exportPassword: CharArray? = null
    private var importUri: String? = null

    // --- export -------------------------------------------------------------------------------------------

    fun startExport() {
        if (isBusy()) return
        _ui.value = TransferUi.AskExportPassword
    }

    fun startExportPlain() {
        if (isBusy()) return
        _ui.value = TransferUi.AskPlainWarning()
    }

    /** CSV for spreadsheets: unencrypted, so it goes through the same warning as the plain JSON export. */
    fun startExportCsv() {
        if (isBusy()) return
        _ui.value = TransferUi.AskPlainWarning(csv = true)
    }

    /** Returns the validation issue (dialog stays open) or null when accepted. */
    fun confirmExportPassword(password: CharSequence, confirm: CharSequence): PasswordIssue? {
        PasswordPolicy.check(password, confirm)?.let { return it }
        wipeExportPassword()
        exportPassword = password.toString().toCharArray()
        _ui.value = TransferUi.LaunchExportPicker(plain = false)
        return null
    }

    fun confirmPlainExport() {
        wipeExportPassword()
        val csv = (_ui.value as? TransferUi.AskPlainWarning)?.csv == true
        _ui.value = TransferUi.LaunchExportPicker(plain = true, csv = csv)
    }

    /** Called by the UI right after it launched the picker, so a rotation does not launch it twice. */
    fun onExportPickerLaunched() {
        val s = _ui.value
        if (s is TransferUi.LaunchExportPicker) _ui.value = TransferUi.AwaitingExportTarget(s.plain, s.csv)
    }

    /** [uri] null = the user backed out of the picker. */
    fun onExportTarget(uri: String?) {
        val (plain, csv) = (_ui.value as? TransferUi.AwaitingExportTarget)?.let { it.plain to it.csv }
            ?: (_ui.value as? TransferUi.LaunchExportPicker)?.let { it.plain to it.csv }
            ?: return
        if (uri == null) {
            wipeExportPassword()
            _ui.value = TransferUi.Idle
            return
        }
        val password = exportPassword
        exportPassword = null
        _ui.value = TransferUi.Working
        viewModelScope.launch {
            val ok = try {
                val out = withContext(Dispatchers.IO) { io().openOutput(uri) }
                if (out == null) false
                else {
                    out.use {
                        if (csv) store.exportCsv(it)
                        else if (plain) store.exportPlain(it)
                        else store.exportEncrypted(password ?: error("no password"), it)
                    }
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            } finally {
                password?.fill('\u0000')
            }
            _ui.value = TransferUi.Idle
            _events.trySend(if (ok) TransferEvent.ExportDone(plain, csv) else TransferEvent.ExportFailed)
        }
    }

    // --- import -------------------------------------------------------------------------------------------

    fun startImport() {
        if (isBusy()) return
        _ui.value = TransferUi.LaunchImportPicker
    }

    fun onImportPickerLaunched() {
        if (_ui.value == TransferUi.LaunchImportPicker) _ui.value = TransferUi.AwaitingImportSource
    }

    /** [uri] null = the user backed out of the picker. */
    fun onImportSource(uri: String?) {
        if (uri == null) {
            _ui.value = TransferUi.Idle
            return
        }
        importUri = uri
        runImport(password = null)
    }

    /** Password typed in the import dialog. Wiped after use. */
    fun submitImportPassword(password: CharSequence) {
        runImport(password.toString().toCharArray())
    }

    fun cancelImport() {
        importUri = null
        _ui.value = TransferUi.Idle
    }

    private fun runImport(password: CharArray?) {
        val uri = importUri ?: run {
            _ui.value = TransferUi.Idle
            return
        }
        _ui.value = TransferUi.Working
        viewModelScope.launch {
            val result: ImportResult? = try {
                val input = withContext(Dispatchers.IO) { io().openInput(uri) }
                if (input == null) null else input.use { store.import(it, password) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                password?.fill('\u0000')
            }
            when {
                result == null -> {
                    importUri = null
                    _ui.value = TransferUi.Idle
                    _events.trySend(TransferEvent.ImportUnreadable)
                }
                result == ImportResult.WrongPassword -> {
                    // Without a password this just means "the file is encrypted": ask. With one: wrong password.
                    _ui.value = TransferUi.AskImportPassword(wrong = password != null)
                }
                else -> {
                    importUri = null
                    _ui.value = TransferUi.Idle
                    _events.trySend(TransferEvent.ImportFinished(result))
                }
            }
        }
    }

    // --- misc ---------------------------------------------------------------------------------------------

    /** Dismiss whichever dialog is showing (back / cancel). */
    fun dismiss() {
        when (_ui.value) {
            TransferUi.Working -> Unit
            else -> {
                wipeExportPassword()
                importUri = null
                _ui.value = TransferUi.Idle
            }
        }
    }

    private fun isBusy() = _ui.value != TransferUi.Idle

    private fun wipeExportPassword() {
        exportPassword?.fill('\u0000')
        exportPassword = null
    }

    override fun onCleared() {
        wipeExportPassword()
    }

    class Factory(private val store: HistoryStore, private val context: Context) : ViewModelProvider.Factory {
        private val appContext = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(HistoryTransferViewModel::class.java)) { "Unknown ViewModel $modelClass" }
            return HistoryTransferViewModel(store) { ContentResolverTransferIo(appContext) } as T
        }
    }
}
