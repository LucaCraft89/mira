// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Log
import androidx.room.Room
import io.github.lucacraft89.mira.core.data.internal.AndroidKeyProvider
import io.github.lucacraft89.mira.core.data.internal.DecodeResult
import io.github.lucacraft89.mira.core.data.internal.ExportCodec
import io.github.lucacraft89.mira.core.data.internal.ExportEnvelope
import io.github.lucacraft89.mira.core.data.internal.FtsQuery
import io.github.lucacraft89.mira.core.data.internal.HistoryDao
import io.github.lucacraft89.mira.core.data.internal.HistoryDatabase
import io.github.lucacraft89.mira.core.data.internal.KeyProvider
import io.github.lucacraft89.mira.core.data.internal.PendingApplier
import io.github.lucacraft89.mira.core.data.internal.PendingLog
import io.github.lucacraft89.mira.core.data.internal.PendingLogMerger
import io.github.lucacraft89.mira.core.data.internal.PendingRecord
import io.github.lucacraft89.mira.core.data.internal.RecordPolicy
import io.github.lucacraft89.mira.core.data.internal.SettingsFile
import io.github.lucacraft89.mira.core.data.internal.WrapMode
import io.github.lucacraft89.mira.core.data.internal.WrappedKeyFile
import io.github.lucacraft89.mira.core.data.internal.toEntry
import io.github.lucacraft89.mira.core.data.internal.toExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher

/** Create exactly one per process (it owns the DB connection and the lock state). */
fun createHistoryStore(context: Context): HistoryStore = HistoryStoreImpl(context)

/**
 * Encrypted history: Room on SQLCipher, key wrapped by the Android Keystore. See SPEC §4 and the
 * package `internal` for the pure pieces (crypto, pending log, export codec, merge rules).
 *
 * Threading: everything that mutates key/DB lifecycle runs under [ops]; [lock] only swaps a few
 * references and closes the DB on [io], so it is safe to call from lifecycle callbacks. [beginUnlock] is
 * not suspending (the interface says so) but may touch the Keystore (and on the very first call generate
 * an RSA key pair), so call it off the main thread if you can.
 */
class HistoryStoreImpl internal constructor(
    context: Context,
    private val keys: KeyProvider,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    stateDir: File,
) : HistoryStore {

    constructor(
        context: Context,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        context.applicationContext,
        AndroidKeyProvider(context.applicationContext),
        scope,
        io,
        context.applicationContext.noBackupFilesDir,
    )

    private val appContext = context.applicationContext
    private val settings = SettingsFile(File(stateDir, "history-settings.properties"))
    private val keyFile = WrappedKeyFile(File(stateDir, "history.key"))
    private val log = PendingLog(File(stateDir, "history-pending"))
    private val codec = ExportCodec()

    private val ops = Mutex()
    private val keyLock = Any()
    private val stateLock = Any()

    @Volatile private var db: HistoryDatabase? = null
    private var dbKey: ByteArray? = null

    private val _lockEnabled: MutableStateFlow<Boolean>
    private val _recordingPaused: MutableStateFlow<Boolean>
    private val _lockState: MutableStateFlow<LockState>

    init {
        val s = settings.read()
        // The wrapped-key file's tag is the truth for the mode (it is written before the setting).
        val enabled = when (keyFile.read()?.mode) {
            WrapMode.AuthRsa -> true
            WrapMode.PlainAes -> false
            null -> s.lockEnabled
        }
        if (enabled != s.lockEnabled) settings.write(s.copy(lockEnabled = enabled))
        _lockEnabled = MutableStateFlow(enabled)
        _recordingPaused = MutableStateFlow(s.recordingPaused)
        _lockState = MutableStateFlow(if (enabled) LockState.Locked else LockState.Unlocked)
    }

    override val lockState: StateFlow<LockState> = _lockState.asStateFlow()
    override val lockEnabled: StateFlow<Boolean> = _lockEnabled.asStateFlow()
    override val recordingPaused: StateFlow<Boolean> = _recordingPaused.asStateFlow()

    // ---- recording -------------------------------------------------------------------------------

    override suspend fun record(item: NewHistoryItem) {
        if (_recordingPaused.value || RecordPolicy.isRejected(item)) return
        try {
            ops.withLock {
                withContext(io) {
                    val d = db ?: if (!_lockEnabled.value) openPlain() else null
                    if (d != null) {
                        d.dao().recordScan(item.text, item.format, item.type, item.source.name, item.atMs)
                    } else {
                        val rec = PendingRecord(
                            text = item.text, format = item.format, type = item.type,
                            source = item.source.name, atMs = item.atMs,
                        )
                        log.append(keys.logCipher().encrypt(rec.toBytes()))
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never crash the scanner over history; never log content.
            Log.w(TAG, "record failed: ${e.javaClass.simpleName}")
        }
    }

    // ---- unlock / lock ---------------------------------------------------------------------------

    override fun beginUnlock(): Cipher? {
        if (!_lockEnabled.value || db != null) return null
        return try {
            authUnwrapCipher()
        } catch (_: KeyPermanentlyInvalidatedException) {
            // Secure lock screen removed / keys wiped: the history can never be decrypted again.
            resetAll()
            authUnwrapCipher()
        }
    }

    private fun authUnwrapCipher(): Cipher? = synchronized(keyLock) {
        if (!keys.isDeviceSecure()) {
            // No secure lock screen => an auth-bound key cannot exist. Run unlocked instead of failing.
            resetAll()
            _lockEnabled.value = false
            settings.write(settings.read().copy(lockEnabled = false))
            openPlain()
            return null
        }
        val wrapped = loadOrProvisionAuthWrapped()
        keys.authWrapper().beginUnwrap(wrapped)
    }

    private fun loadOrProvisionAuthWrapped(): ByteArray {
        keyFile.read()?.takeIf { it.mode == WrapMode.AuthRsa }?.let { return it.wrapped }
        // First run (or the key file did not survive a restore): any DB on disk is unreadable.
        appContext.deleteDatabase(DB_NAME)
        val key = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        try {
            val wrapped = keys.authWrapper().wrap(key) // public-key operation, no auth needed
            keyFile.write(WrapMode.AuthRsa, wrapped)
            return wrapped
        } finally {
            key.fill(0)
        }
    }

    override suspend fun finishUnlock(authorisedCipher: Cipher) {
        ops.withLock {
            if (db != null) return
            withContext(io) {
                val wrapped = synchronized(keyLock) { keyFile.read()?.takeIf { it.mode == WrapMode.AuthRsa } }
                    ?.wrapped ?: error("No wrapped key; call beginUnlock first")
                val key = keys.authWrapper().unwrap(wrapped, authorisedCipher)
                val database = try {
                    buildAndVerify(key)
                } catch (e: Throwable) {
                    key.fill(0)
                    throw e
                }
                mergePending(database)
                publish(database, key)
            }
        }
    }

    override fun lock() {
        if (!_lockEnabled.value) return
        val old: HistoryDatabase?
        synchronized(stateLock) {
            _lockState.value = LockState.Locked
            dbKey?.fill(0)
            dbKey = null
            old = db
            db = null
        }
        if (old != null) scope.launch(io) { runCatching { old.close() } }
    }

    private fun openPlain(): HistoryDatabase? = synchronized(keyLock) {
        db?.let { return it }
        val existing = keyFile.read()
        val key = if (existing?.mode == WrapMode.PlainAes) {
            keys.plainWrapper().unwrap(existing.wrapped, null)
        } else {
            appContext.deleteDatabase(DB_NAME)
            val fresh = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
            keyFile.write(WrapMode.PlainAes, keys.plainWrapper().wrap(fresh))
            fresh
        }
        val database = try {
            buildAndVerify(key)
        } catch (e: Throwable) {
            key.fill(0)
            throw e
        }
        publish(database, key)
        database
    }

    private fun buildAndVerify(key: ByteArray): HistoryDatabase {
        System.loadLibrary("sqlcipher")
        // SQLCipher raw-key syntax: skips the (slow) passphrase KDF; the key is already 256 random bits.
        val hex = key.joinToString("") { "%02x".format(it) }
        val pass = "x'$hex'".toByteArray(Charsets.US_ASCII)
        val database = Room.databaseBuilder(appContext, HistoryDatabase::class.java, DB_NAME)
            .openHelperFactory(SupportOpenHelperFactory(pass))
            .build()
        try {
            database.openHelper.writableDatabase // forces open: wrong key / corrupt file fails here
        } catch (e: Throwable) {
            runCatching { database.close() }
            throw e
        }
        return database
    }

    private fun publish(database: HistoryDatabase, key: ByteArray) = synchronized(stateLock) {
        dbKey = key
        db = database
        _lockState.value = LockState.Unlocked
    }

    private suspend fun mergePending(database: HistoryDatabase) {
        try {
            val merger = PendingLogMerger(log, keys.logCipher(), DaoApplier(database.dao()))
            merger.merge()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Typically the Keystore refusing the log key. The log stays intact and is retried next unlock.
            Log.w(TAG, "pending merge deferred: ${e.javaClass.simpleName}")
        }
    }

    private class DaoApplier(private val dao: HistoryDao) : PendingApplier {
        override suspend fun apply(records: List<PendingRecord>) = dao.applyPending(records)
        override suspend fun forget(ids: List<String>) {
            ids.chunked(500).forEach { dao.deleteApplied(it) }
        }
    }

    /** Wipes DB, keys and pending log. Only for unrecoverable key loss. */
    private fun resetAll() {
        synchronized(stateLock) {
            _lockState.value = LockState.Locked
            dbKey?.fill(0)
            dbKey = null
            runCatching { db?.close() }
            db = null
        }
        appContext.deleteDatabase(DB_NAME)
        keyFile.delete()
        runCatching {
            keys.deleteAuthKeys()
            keys.deletePlainKey()
            keys.deleteLogKey()
        }
        log.clearAll()
    }

    // ---- settings --------------------------------------------------------------------------------

    override suspend fun setLockEnabled(enabled: Boolean) {
        ops.withLock {
            if (enabled == _lockEnabled.value) return
            withContext(io) {
                val database = db ?: if (!_lockEnabled.value) openPlain() else null
                checkNotNull(database) { "History must be unlocked to change the lock setting" }
                if (enabled) check(keys.isDeviceSecure()) { "A secure lock screen is required" }
                // Records only reach the log while locked, so it is empty here; make sure (and migrate
                // any crash leftovers) before the log key pair is replaced.
                mergePending(database)
                check(log.isEmpty()) { "Pending log could not be merged" }
                val key = checkNotNull(dbKey) { "no key" }
                synchronized(keyLock) {
                    if (enabled) {
                        keyFile.write(WrapMode.AuthRsa, keys.authWrapper().wrap(key))
                        settings.write(settings.read().copy(lockEnabled = true))
                        keys.deletePlainKey()
                    } else {
                        keyFile.write(WrapMode.PlainAes, keys.plainWrapper().wrap(key))
                        settings.write(settings.read().copy(lockEnabled = false))
                        keys.deleteAuthKeys()
                    }
                    keys.deleteLogKey() // recreated on demand with the right binding; the log is empty
                }
                _lockEnabled.value = enabled
            }
        }
    }

    override suspend fun setRecordingPaused(paused: Boolean) {
        _recordingPaused.value = paused
        withContext(io) { settings.write(settings.read().copy(recordingPaused = paused)) }
    }

    // ---- queries and edits -----------------------------------------------------------------------

    private suspend fun database(): HistoryDatabase? {
        db?.let { return it }
        if (_lockEnabled.value) return null
        return ops.withLock { withContext(io) { db ?: openPlain() } }
    }

    private suspend fun requireDao(): HistoryDao =
        (database() ?: throw IllegalStateException("History is locked")).dao()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun entries(query: String): Flow<List<HistoryEntry>> =
        _lockState.flatMapLatest { state ->
            if (state != LockState.Unlocked) {
                flowOf(emptyList())
            } else {
                flow {
                    val dao = database()?.dao() ?: return@flow emit(emptyList())
                    val match = FtsQuery.build(query)
                    val rows = if (match == null) dao.observeAll() else dao.observeSearch(match)
                    emitAll(rows.map { list -> list.map { it.toEntry() } })
                }
            }
        }.flowOn(io)

    override suspend fun entry(id: Long): HistoryEntry? = requireDao().byId(id)?.toEntry()

    override suspend fun setPinned(id: Long, pinned: Boolean) =
        requireDao().mutate(id) { it.copy(pinned = pinned) }

    override suspend fun rename(id: Long, title: String?) =
        requireDao().mutate(id) { it.copy(title = title?.takeIf { t -> t.isNotBlank() }) }

    override suspend fun setNotes(id: Long, notes: String?) =
        requireDao().mutate(id) { it.copy(notes = notes?.takeIf { n -> n.isNotBlank() }) }

    override suspend fun delete(id: Long) = requireDao().delete(id)

    override suspend fun clearAll() = requireDao().clear()

    // ---- export / import -------------------------------------------------------------------------

    private suspend fun snapshot(): ExportEnvelope {
        val rows = requireDao().all()
        return ExportEnvelope(
            exportedAtMs = System.currentTimeMillis(),
            entries = rows.map { it.toEntry().toExport() },
        )
    }

    override suspend fun exportEncrypted(password: CharArray, out: OutputStream) {
        val env = snapshot()
        val bytes = withContext(Dispatchers.Default) { codec.encodeEncrypted(env, password) }
        withContext(io) { out.write(bytes); out.flush() }
    }

    override suspend fun exportPlain(out: OutputStream) {
        val bytes = codec.encodePlain(snapshot())
        withContext(io) { out.write(bytes); out.flush() }
    }

    override suspend fun exportCsv(out: OutputStream) {
        val entries = requireDao().all().map { it.toEntry() }.sortedWith(compareByDescending<HistoryEntry> { it.pinned }.thenByDescending { it.lastSeenMs })
        val bytes = HistoryCsv.encode(entries)
        withContext(io) { out.write(bytes); out.flush() }
    }

    override suspend fun import(input: InputStream, password: CharArray?): ImportResult {
        val dao = requireDao()
        val data = withContext(io) { readBounded(input) } ?: return ImportResult.Corrupt
        return when (val r = withContext(Dispatchers.Default) { codec.decode(data, password) }) {
            DecodeResult.Corrupt -> ImportResult.Corrupt
            DecodeResult.WrongPassword -> ImportResult.WrongPassword
            is DecodeResult.Ok -> {
                val (added, merged) = dao.importEntries(r.envelope.entries)
                ImportResult.Success(added, merged)
            }
        }
    }

    private fun readBounded(input: InputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            buf.write(chunk, 0, n)
            if (buf.size() > MAX_IMPORT_BYTES) return null
        }
        return buf.toByteArray()
    }

    private companion object {
        const val TAG = "MiraHistory"
        const val DB_NAME = "mira-history.db"
        const val KEY_BYTES = 32
        const val MAX_IMPORT_BYTES = 64 * 1024 * 1024
    }
}
