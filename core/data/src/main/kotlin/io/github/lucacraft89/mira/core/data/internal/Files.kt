// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import java.io.File
import java.io.FileOutputStream
import java.util.Properties

/** Writes [bytes] to [target] via a synced temp file + rename so readers never see a partial file. */
internal fun atomicWrite(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, target.name + ".tmp")
    FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
    if (!tmp.renameTo(target)) {
        target.delete()
        check(tmp.renameTo(target)) { "cannot replace ${target.name}" }
    }
}

/**
 * Tiny key=value file for the two user settings. A file in `noBackupFilesDir` (rather than
 * DataStore/SharedPreferences) because: it must be readable synchronously when the store is constructed
 * (the initial [lockEnabled] decides the initial LockState), it is two booleans, and it must NOT be
 * restored by Android backup onto a device where the Keystore keys do not exist.
 */
internal class SettingsFile(private val file: File) {
    data class Values(val lockEnabled: Boolean = true, val recordingPaused: Boolean = false)

    @Synchronized
    fun read(): Values {
        val p = Properties()
        runCatching { file.inputStream().use(p::load) }
        return Values(
            lockEnabled = p.getProperty("lockEnabled")?.toBooleanStrictOrNull() ?: true,
            recordingPaused = p.getProperty("recordingPaused")?.toBooleanStrictOrNull() ?: false,
        )
    }

    @Synchronized
    fun write(v: Values) {
        val p = Properties()
        p.setProperty("lockEnabled", v.lockEnabled.toString())
        p.setProperty("recordingPaused", v.recordingPaused.toString())
        val out = java.io.ByteArrayOutputStream()
        p.store(out, null)
        atomicWrite(file, out.toByteArray())
    }
}

/** How the DB key on disk is wrapped. The file's tag is the source of truth for the lock mode. */
internal enum class WrapMode(val tag: Byte) {
    /** RSA, auth-bound private key (lock enabled). */
    AuthRsa(1),

    /** AES-GCM, plain Keystore key (lock disabled). */
    PlainAes(2),
}

internal class WrappedKeyFile(private val file: File) {
    class Content(val mode: WrapMode, val wrapped: ByteArray)

    fun exists() = file.exists()

    fun read(): Content? {
        val b = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (b.size < 2) return null
        val mode = WrapMode.entries.firstOrNull { it.tag == b[0] } ?: return null
        return Content(mode, b.copyOfRange(1, b.size))
    }

    fun write(mode: WrapMode, wrapped: ByteArray) = atomicWrite(file, byteArrayOf(mode.tag) + wrapped)

    fun delete() { file.delete() }
}
