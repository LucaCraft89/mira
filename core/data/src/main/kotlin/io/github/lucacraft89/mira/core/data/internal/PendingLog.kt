// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.CRC32
import javax.crypto.AEADBadTagException

/** One scan captured while the history was locked. [id] makes merging idempotent. */
@Serializable
internal data class PendingRecord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val format: String,
    val type: String,
    val source: String,
    val atMs: Long,
) {
    fun toBytes(): ByteArray = json.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun fromBytes(b: ByteArray): PendingRecord = json.decodeFromString(serializer(), String(b, Charsets.UTF_8))
    }
}

/**
 * Append-only file of opaque encrypted blobs. Frame: len(4) | crc32(4) | blob. A torn tail (crash mid
 * write) fails the length/CRC check and is ignored. Merging first renames the live file to a unique
 * `*.merging` file (atomic), so appends that arrive during a merge land in a fresh file and are never lost.
 */
internal class PendingLog(private val dir: File) {
    private val live = File(dir, LIVE)

    /** The files being (or left half-)merged plus their frames. Pass back to [commit] once the DB has committed. */
    class Batch(internal val files: List<File>, val frames: List<ByteArray>)

    @Synchronized
    fun append(blob: ByteArray) {
        dir.mkdirs()
        val crc = CRC32().apply { update(blob) }.value.toInt()
        val frame = ByteBuffer.allocate(8 + blob.size).putInt(blob.size).putInt(crc).put(blob).array()
        FileOutputStream(live, true).use { out ->
            out.write(frame)
            out.fd.sync()
        }
    }

    @Synchronized
    fun isEmpty(): Boolean = !live.exists() && mergingFiles().isEmpty()

    @Synchronized
    fun beginMerge(): Batch {
        if (live.exists() && live.length() > 0) {
            val target = File(dir, "pending-${System.nanoTime()}-${UUID.randomUUID()}$MERGING")
            if (!live.renameTo(target)) throw IOException("cannot rotate pending log")
        } else if (live.exists()) {
            live.delete()
        }
        val files = mergingFiles()
        return Batch(files, files.flatMap { readFrames(it) })
    }

    /** Delete only the files that were read into [batch]. Call after the DB transaction has committed. */
    @Synchronized
    fun commit(batch: Batch) {
        batch.files.forEach { if (it.exists() && !it.delete()) throw IOException("cannot delete ${it.name}") }
    }

    /** Drops everything (used only when the keys are gone for good and the records are unreadable). */
    @Synchronized
    fun clearAll() {
        live.delete()
        mergingFiles().forEach { it.delete() }
    }

    private fun mergingFiles(): List<File> =
        dir.listFiles { f -> f.name.endsWith(MERGING) }?.sortedBy { it.name }.orEmpty()

    private fun readFrames(f: File): List<ByteArray> {
        val bytes = f.readBytes()
        val b = ByteBuffer.wrap(bytes)
        val out = ArrayList<ByteArray>()
        while (b.remaining() >= 8) {
            val len = b.getInt()
            val crc = b.getInt()
            if (len < 0 || len > b.remaining()) break // torn tail
            val blob = ByteArray(len).also(b::get)
            if (CRC32().apply { update(blob) }.value.toInt() != crc) break
            out += blob
        }
        return out
    }

    private companion object {
        const val LIVE = "pending.log"
        const val MERGING = ".merging"
    }
}

/**
 * Applies decrypted records to the DB. [apply] must be atomic and idempotent per [PendingRecord.id]
 * (the Room implementation records applied ids in the same transaction); [forget] prunes that ledger
 * after the log file has been deleted.
 */
internal interface PendingApplier {
    suspend fun apply(records: List<PendingRecord>)
    suspend fun forget(ids: List<String>)
}

internal class PendingLogMerger(
    private val log: PendingLog,
    private val cipher: RecordCipher,
    private val applier: PendingApplier,
) {
    /**
     * Decrypts and merges everything pending; returns the number of records read. Corrupt or tampered
     * records are skipped. Any other failure (notably the Keystore refusing the private key because the
     * user is not authenticated) aborts with the log untouched so the next unlock retries.
     * Crash safety: the log files are deleted only after [PendingApplier.apply] committed; a replay
     * after a crash in between is a no-op thanks to the applier's ledger.
     */
    suspend fun merge(): Int {
        val batch = log.beginMerge()
        if (batch.frames.isEmpty()) {
            log.commit(batch)
            return 0
        }
        val seen = HashSet<String>()
        val records = ArrayList<PendingRecord>()
        for (frame in batch.frames) {
            val rec = try {
                PendingRecord.fromBytes(cipher.decrypt(frame))
            } catch (_: AEADBadTagException) {
                continue
            } catch (_: IllegalArgumentException) {
                continue
            } catch (_: SerializationException) {
                continue
            }
            if (seen.add(rec.id) && !RecordPolicy.isRejected(rec.text, rec.type)) records += rec
        }
        applier.apply(records)
        log.commit(batch)
        applier.forget(records.map { it.id })
        return batch.frames.size
    }
}
