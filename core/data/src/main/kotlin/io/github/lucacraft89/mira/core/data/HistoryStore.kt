// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher

enum class HistorySource { Scanned, Created }

/** What the scanner / create flow hands over. [type] is `ContentType.name` from core:parser (kept as a string to avoid a dependency). */
data class NewHistoryItem(
    val text: String,
    val format: String,
    val type: String,
    val source: HistorySource,
    val atMs: Long,
)

data class HistoryEntry(
    val id: Long,
    val text: String,
    val format: String,
    val type: String,
    val source: HistorySource,
    val title: String?,
    val notes: String?,
    val pinned: Boolean,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val timesSeen: Int,
)

sealed interface LockState {
    /** History is encrypted and not readable: [HistoryStore.record] still works (pending log). */
    data object Locked : LockState
    data object Unlocked : LockState
}

sealed interface ImportResult {
    data class Success(val added: Int, val merged: Int) : ImportResult
    data object WrongPassword : ImportResult
    data object Corrupt : ImportResult
}

/**
 * The seam between the UI and the encrypted history (SPEC §4).
 *
 * Security model: the SQLCipher key is wrapped by an auth-bound Keystore key. [record] must work while
 * [LockState.Locked] by encrypting into a pending log with a no-auth public key; the log is merged into the
 * DB on the next unlock. `FIDO:/` and `otpauth:` payloads are never stored (the store enforces this itself,
 * whatever the caller does).
 */
interface HistoryStore {
    val lockState: StateFlow<LockState>

    /** Whether the biometric/device-credential lock is on (default true). */
    val lockEnabled: StateFlow<Boolean>

    /** Whether recording is paused (Settings: "pause history"). */
    val recordingPaused: StateFlow<Boolean>

    /** Works while locked. Dedups by [NewHistoryItem.text]: same content bumps the timestamp. */
    suspend fun record(item: NewHistoryItem)

    /**
     * Cipher to wrap in a `BiometricPrompt.CryptoObject`; null when the lock is disabled or already unlocked.
     * After a successful authentication pass the same (now authorised) cipher to [finishUnlock].
     */
    fun beginUnlock(): Cipher?
    suspend fun finishUnlock(authorisedCipher: Cipher)

    /** Zero the key in memory and close the DB (called when the app goes to background / screen off). */
    fun lock()

    /** Turning the lock off/on re-wraps the key; requires the store to be unlocked first. */
    suspend fun setLockEnabled(enabled: Boolean)
    suspend fun setRecordingPaused(paused: Boolean)

    /** Empty query = everything; pinned first, then newest. Only valid while unlocked (empty flow otherwise). */
    fun entries(query: String = ""): Flow<List<HistoryEntry>>
    suspend fun entry(id: Long): HistoryEntry?
    suspend fun setPinned(id: Long, pinned: Boolean)
    suspend fun rename(id: Long, title: String?)
    suspend fun setNotes(id: Long, notes: String?)
    suspend fun delete(id: Long)
    suspend fun clearAll()

    /** Password-encrypted export (AES-GCM, PBKDF2). */
    suspend fun exportEncrypted(password: CharArray, out: OutputStream)

    /** Plain JSON: UI must show the "unencrypted, contains Wi-Fi passwords" warning first. */
    suspend fun exportPlain(out: OutputStream)

    /** Plain CSV for spreadsheets ([HistoryCsv]): same warning as [exportPlain] applies. Not importable. */
    suspend fun exportCsv(out: OutputStream)

    /** Auto-detects encrypted vs plain; [password] only needed for encrypted files. */
    suspend fun import(input: InputStream, password: CharArray?): ImportResult
}
