// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.ImportResult
import io.github.lucacraft89.mira.core.data.LockState
import io.github.lucacraft89.mira.core.data.NewHistoryItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

/**
 * In-memory [HistoryStore] for previews and tests. Simulates the lock: while locked [entries] is empty and
 * [record] goes to a pending log that is merged on [finishUnlock]. [beginUnlock] hands out a real (JVM) AES cipher;
 * there is no real authentication, tests call [finishUnlock] directly.
 *
 * Export files use a trivial private format (not the real encrypted format): enough to round-trip through
 * [import], to detect a wrong password and to reject garbage.
 */
class FakeHistoryStore(
    initialEntries: List<HistoryEntry> = emptyList(),
    startLocked: Boolean = false,
    lockEnabled: Boolean = true,
    private val clock: () -> Long = System::currentTimeMillis,
) : HistoryStore {
    private val _lockState = MutableStateFlow<LockState>(if (startLocked && lockEnabled) LockState.Locked else LockState.Unlocked)
    private val _lockEnabled = MutableStateFlow(lockEnabled)
    private val _paused = MutableStateFlow(false)
    private val all = MutableStateFlow(initialEntries)
    private val pending = ArrayList<NewHistoryItem>()
    private var nextId = (initialEntries.maxOfOrNull { it.id } ?: 0L) + 1

    override val lockState: StateFlow<LockState> = _lockState
    override val lockEnabled: StateFlow<Boolean> = _lockEnabled
    override val recordingPaused: StateFlow<Boolean> = _paused

    /** Counters for tests. */
    var beginUnlockCalls = 0
        private set
    var finishUnlockCalls = 0
        private set
    var lockCalls = 0
        private set

    /** Items recorded while locked and not merged yet. */
    val pendingCount: Int get() = pending.size

    /** Everything in the store regardless of the lock (test inspection only). */
    fun snapshot(): List<HistoryEntry> = all.value

    // --- recording ----------------------------------------------------------------------------------------

    override suspend fun record(item: NewHistoryItem) {
        if (_paused.value || neverStored(item.text)) return
        if (_lockState.value == LockState.Locked) pending += item else apply(item)
    }

    private fun apply(item: NewHistoryItem) {
        val list = all.value
        val existing = list.firstOrNull { it.text == item.text }
        all.value = if (existing != null) {
            list.map {
                if (it.id == existing.id) it.copy(lastSeenMs = maxOf(it.lastSeenMs, item.atMs), timesSeen = it.timesSeen + 1) else it
            }
        } else {
            list + HistoryEntry(
                id = nextId++, text = item.text, format = item.format, type = item.type, source = item.source,
                title = null, notes = null, pinned = false, firstSeenMs = item.atMs, lastSeenMs = item.atMs, timesSeen = 1,
            )
        }
    }

    // --- lock ---------------------------------------------------------------------------------------------

    override fun beginUnlock(): Cipher? {
        beginUnlockCalls++
        if (!_lockEnabled.value || _lockState.value == LockState.Unlocked) return null
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }

    override suspend fun finishUnlock(authorisedCipher: Cipher) {
        finishUnlockCalls++
        pending.toList().also { pending.clear() }.forEach(::apply)
        _lockState.value = LockState.Unlocked
    }

    override fun lock() {
        lockCalls++
        if (_lockEnabled.value) _lockState.value = LockState.Locked
    }

    override suspend fun setLockEnabled(enabled: Boolean) {
        requireUnlocked()
        _lockEnabled.value = enabled
        if (!enabled) _lockState.value = LockState.Unlocked
    }

    override suspend fun setRecordingPaused(paused: Boolean) {
        _paused.value = paused
    }

    // --- reading and editing ------------------------------------------------------------------------------

    /** Pinned first, then newest; search matches title, notes and text (Wi-Fi: SSID only, never the password). */
    override fun entries(query: String): Flow<List<HistoryEntry>> = combine(all, _lockState) { list, lock ->
        if (lock == LockState.Locked) emptyList()
        else list.filter { matches(it, query) }
            .sortedWith(compareByDescending<HistoryEntry> { it.pinned }.thenByDescending { it.lastSeenMs })
    }

    override suspend fun entry(id: Long): HistoryEntry? {
        if (_lockState.value == LockState.Locked) return null
        return all.value.firstOrNull { it.id == id }
    }

    override suspend fun setPinned(id: Long, pinned: Boolean) = edit(id) { it.copy(pinned = pinned) }

    override suspend fun rename(id: Long, title: String?) = edit(id) { it.copy(title = title) }

    override suspend fun setNotes(id: Long, notes: String?) = edit(id) { it.copy(notes = notes) }

    override suspend fun delete(id: Long) {
        requireUnlocked()
        all.value = all.value.filterNot { it.id == id }
    }

    override suspend fun clearAll() {
        requireUnlocked()
        all.value = emptyList()
        pending.clear()
    }

    private fun edit(id: Long, change: (HistoryEntry) -> HistoryEntry) {
        requireUnlocked()
        all.value = all.value.map { if (it.id == id) change(it) else it }
    }

    private fun requireUnlocked() = check(_lockState.value == LockState.Unlocked) { "History is locked" }

    private fun matches(e: HistoryEntry, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val haystack = buildString {
            append(e.title.orEmpty()).append('\n').append(e.notes.orEmpty()).append('\n')
            append(if (e.text.startsWith("WIFI:", ignoreCase = true)) wifiSsid(e.text) else e.text)
        }
        return haystack.contains(q, ignoreCase = true)
    }

    // --- export / import (private fake format) ------------------------------------------------------------

    override suspend fun exportEncrypted(password: CharArray, out: OutputStream) {
        requireUnlocked()
        write(out, ENC_HEADER, b64(String(password)))
    }

    override suspend fun exportPlain(out: OutputStream) {
        requireUnlocked()
        write(out, PLAIN_HEADER, null)
    }

    override suspend fun exportCsv(out: OutputStream) {
        requireUnlocked()
        out.write(io.github.lucacraft89.mira.core.data.HistoryCsv.encode(all.value))
        out.flush()
    }

    private fun write(out: OutputStream, header: String, passwordLine: String?) {
        val lines = ArrayList<String>()
        lines += header
        passwordLine?.let { lines += it }
        all.value.forEach { e ->
            lines += listOf(
                b64(e.text), b64(e.format), b64(e.type), e.source.name, opt(e.title), opt(e.notes),
                e.pinned.toString(), e.firstSeenMs.toString(), e.lastSeenMs.toString(), e.timesSeen.toString(),
            ).joinToString(",")
        }
        out.write(lines.joinToString("\n").toByteArray())
        out.flush()
    }

    override suspend fun import(input: InputStream, password: CharArray?): ImportResult {
        requireUnlocked()
        val lines = try {
            input.readBytes().toString(Charsets.UTF_8).split("\n")
        } catch (e: Exception) {
            return ImportResult.Corrupt
        }
        val rows: List<String>
        when (lines.firstOrNull()) {
            PLAIN_HEADER -> rows = lines.drop(1)
            ENC_HEADER -> {
                val expected = lines.getOrNull(1) ?: return ImportResult.Corrupt
                if (password == null || b64(String(password)) != expected) return ImportResult.WrongPassword
                rows = lines.drop(2)
            }
            else -> return ImportResult.Corrupt
        }
        val parsed = try {
            rows.filter { it.isNotEmpty() }.map(::parseRow)
        } catch (e: Exception) {
            return ImportResult.Corrupt
        }
        var added = 0
        var merged = 0
        parsed.forEach { p ->
            val existing = all.value.firstOrNull { it.text == p.text }
            if (existing == null) {
                all.value = all.value + p.copy(id = nextId++)
                added++
            } else {
                all.value = all.value.map {
                    if (it.id == existing.id) {
                        it.copy(
                            firstSeenMs = minOf(it.firstSeenMs, p.firstSeenMs),
                            lastSeenMs = maxOf(it.lastSeenMs, p.lastSeenMs),
                            pinned = it.pinned || p.pinned,
                            title = it.title ?: p.title,
                            notes = it.notes ?: p.notes,
                        )
                    } else it
                }
                merged++
            }
        }
        return ImportResult.Success(added, merged)
    }

    private fun parseRow(line: String): HistoryEntry {
        val f = line.split(",")
        require(f.size == 10)
        return HistoryEntry(
            id = 0, text = unb64(f[0]), format = unb64(f[1]), type = unb64(f[2]), source = HistorySource.valueOf(f[3]),
            title = unopt(f[4]), notes = unopt(f[5]), pinned = f[6].toBooleanStrict(), firstSeenMs = f[7].toLong(),
            lastSeenMs = f[8].toLong(), timesSeen = f[9].toInt(),
        )
    }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun unb64(s: String) = String(Base64.getDecoder().decode(s))
    private fun opt(s: String?) = if (s == null) "-" else "+" + b64(s)
    private fun unopt(s: String): String? = if (s == "-") null else unb64(s.removePrefix("+"))

    companion object {
        private const val PLAIN_HEADER = "MIRA-FAKE-PLAIN"
        private const val ENC_HEADER = "MIRA-FAKE-ENC"

        /** FIDO and 2FA secrets are never stored (the real store enforces this too). */
        fun neverStored(text: String): Boolean {
            val t = text.trimStart()
            return t.startsWith("FIDO:/", ignoreCase = true) || t.startsWith("otpauth:", ignoreCase = true) ||
                t.startsWith("otpauth-migration:", ignoreCase = true)
        }

        private fun wifiSsid(text: String): String =
            Regex("""S:((?:\\.|[^;])*)""").find(text)?.groupValues?.get(1)?.replace(Regex("""\\(.)"""), "$1").orEmpty()

        /** A varied set of entries for previews. */
        fun sampleEntries(now: Long = System.currentTimeMillis()): List<HistoryEntry> {
            val min = 60_000L
            val hour = 60 * min
            val day = 24 * hour
            fun e(id: Long, text: String, fmt: String, type: String, ago: Long, src: HistorySource = HistorySource.Scanned,
                  title: String? = null, pinned: Boolean = false, times: Int = 1) = HistoryEntry(
                id, text, fmt, type, src, title, null, pinned, now - ago - day, now - ago, times,
            )
            return listOf(
                e(1, "https://www.example.co.uk/menu?table=4", "QRCode", "URL", 3 * min, times = 3),
                e(2, "WIFI:T:WPA;S:Cafe Mira;P:correct-horse;;", "QRCode", "WIFI", 2 * hour, pinned = true),
                e(3, "https://bit.ly/3xYz", "QRCode", "URL", 5 * hour, src = HistorySource.Created, title = "Flyer link"),
                e(4, "4006381333931", "EAN13", "BARCODE", day + hour),
                e(5, "BEGIN:VCARD\nVERSION:3.0\nFN:Ada Lovelace\nTEL:+441234567890\nEND:VCARD", "QRCode", "CONTACT", 2 * day),
                e(6, "Remember to buy milk and bread, then call the plumber about the kitchen sink.", "QRCode", "PLAIN_TEXT", 9 * day),
            )
        }
    }
}
