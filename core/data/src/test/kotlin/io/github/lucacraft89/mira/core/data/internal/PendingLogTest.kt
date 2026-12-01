// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream

/** In-memory stand-in for the DAO: a ledger makes apply idempotent, like the Room transaction. */
private class FakeApplier(private val pruneLedger: Boolean = true) : PendingApplier {
    val ledger = mutableSetOf<String>()
    val timesSeen = linkedMapOf<String, Int>()
    var applyCalls = 0

    override suspend fun apply(records: List<PendingRecord>) {
        applyCalls++
        for (r in records) {
            if (!ledger.add(r.id)) continue
            timesSeen.merge(r.text, 1, Int::plus)
        }
    }

    override suspend fun forget(ids: List<String>) { if (pruneLedger) ledger.removeAll(ids.toSet()) }
}

class PendingLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val cipher = HybridRecordCipher(SoftRsa())
    private fun rec(text: String, at: Long = 1) = PendingRecord(text = text, format = "QR_CODE", type = "URL", source = "Scanned", atMs = at)
    private fun dir() = File(tmp.root, "log")
    private fun append(log: PendingLog, r: PendingRecord) = log.append(cipher.encrypt(r.toBytes()))

    @Test fun mergeAppliesInOrderAndEmptiesLog() = runTest {
        val log = PendingLog(dir())
        val applier = FakeApplier()
        listOf("a", "b", "a").forEachIndexed { i, t -> append(log, rec(t, i.toLong())) }
        assertEquals(3, PendingLogMerger(log, cipher, applier).merge())
        assertEquals(mapOf("a" to 2, "b" to 1), applier.timesSeen)
        assertTrue(log.isEmpty())
        assertEquals(0, PendingLogMerger(log, cipher, applier).merge())
    }

    @Test fun logFileNeverContainsPlaintext() {
        val log = PendingLog(dir())
        append(log, rec("WIFI:S:Net;P:hunter2;;"))
        val raw = dir().listFiles()!!.single().readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("hunter2"))
        assertFalse(raw.contains("WIFI"))
    }

    @Test fun replayAfterCrashBetweenCommitAndDeleteIsIdempotent() = runTest {
        val log = PendingLog(dir())
        val applier = FakeApplier(pruneLedger = false) // crash happened before the ledger was pruned
        val blobs = listOf(rec("a"), rec("b")).map { cipher.encrypt(it.toBytes()) }
        blobs.forEach(log::append)
        PendingLogMerger(log, cipher, applier).merge()
        // "Crash": the file deletion never happened, so the very same bytes come back.
        blobs.forEach(log::append)
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(mapOf("a" to 1, "b" to 1), applier.timesSeen)
    }

    @Test fun duplicateFramesInOneBatchApplyOnce() = runTest {
        val log = PendingLog(dir())
        val applier = FakeApplier()
        val blob = cipher.encrypt(rec("a").toBytes())
        log.append(blob); log.append(blob)
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(mapOf("a" to 1), applier.timesSeen)
    }

    @Test fun applierFailureKeepsLogForRetry() = runTest {
        val log = PendingLog(dir())
        append(log, rec("a"))
        val boom = object : PendingApplier {
            override suspend fun apply(records: List<PendingRecord>) = throw IllegalStateException("db died")
            override suspend fun forget(ids: List<String>) {}
        }
        assertThrows(IllegalStateException::class.java) { kotlinx.coroutines.runBlocking { PendingLogMerger(log, cipher, boom).merge() } }
        assertFalse(log.isEmpty())
        val applier = FakeApplier()
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(mapOf("a" to 1), applier.timesSeen)
        assertTrue(log.isEmpty())
    }

    @Test fun keystoreRefusalAbortsWithoutLosingRecords() = runTest {
        val log = PendingLog(dir())
        append(log, rec("a"))
        val locked = object : RecordCipher {
            override fun encrypt(plain: ByteArray) = error("n/a")
            override fun decrypt(blob: ByteArray): ByteArray = throw java.security.InvalidKeyException("user not authenticated")
        }
        assertThrows(java.security.InvalidKeyException::class.java) {
            kotlinx.coroutines.runBlocking { PendingLogMerger(log, locked, FakeApplier()).merge() }
        }
        assertFalse(log.isEmpty())
        val applier = FakeApplier()
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(mapOf("a" to 1), applier.timesSeen)
    }

    @Test fun tornTailIsIgnored() = runTest {
        val log = PendingLog(dir())
        append(log, rec("a"))
        append(log, rec("b"))
        // Half-written third frame: valid length header, truncated body.
        FileOutputStream(File(dir(), "pending.log"), true).use { it.write(byteArrayOf(0, 0, 1, 0, 1, 2, 3, 4, 9, 9)) }
        val applier = FakeApplier()
        assertEquals(2, PendingLogMerger(log, cipher, applier).merge())
        assertEquals(setOf("a", "b"), applier.timesSeen.keys)
    }

    @Test fun bitFlippedFrameStopsAtCrcFailure() = runTest {
        val log = PendingLog(dir())
        append(log, rec("a"))
        val f = File(dir(), "pending.log")
        val b = f.readBytes(); b[b.size - 1] = (b[b.size - 1].toInt() xor 1).toByte(); f.writeBytes(b)
        val applier = FakeApplier()
        assertEquals(0, PendingLogMerger(log, cipher, applier).merge())
        assertTrue(applier.timesSeen.isEmpty())
    }

    @Test fun tamperedRecordIsSkippedOthersSurvive() = runTest {
        val log = PendingLog(dir())
        append(log, rec("good"))
        val bad = cipher.encrypt(rec("bad").toBytes())
        bad[bad.size - 1] = (bad[bad.size - 1].toInt() xor 1).toByte() // CRC is computed over the tampered blob
        log.append(bad)
        append(log, rec("good2"))
        val applier = FakeApplier()
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(setOf("good", "good2"), applier.timesSeen.keys)
        assertTrue(log.isEmpty())
    }

    @Test fun recordsAppendedDuringMergeAreNotLost() = runTest {
        val log = PendingLog(dir())
        append(log, rec("a"))
        val batch = log.beginMerge()
        append(log, rec("late")) // arrives after rotation, before commit
        log.commit(batch)
        assertFalse(log.isEmpty())
        val applier = FakeApplier()
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(setOf("late"), applier.timesSeen.keys)
    }

    @Test fun leftoverMergingFileFromCrashIsRecovered() = runTest {
        val log = PendingLog(dir())
        append(log, rec("a"))
        log.beginMerge() // rotated, then "process died" before commit
        append(log, rec("b"))
        val applier = FakeApplier()
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(setOf("a", "b"), applier.timesSeen.keys)
        assertTrue(log.isEmpty())
    }

    @Test fun rejectedPayloadsInLogAreDropped() = runTest {
        val log = PendingLog(dir())
        append(log, rec("otpauth://totp/x?secret=A"))
        append(log, rec("FIDO:/123"))
        append(log, rec("ok"))
        val applier = FakeApplier()
        PendingLogMerger(log, cipher, applier).merge()
        assertEquals(setOf("ok"), applier.timesSeen.keys)
    }

    @Test fun settingsFileRoundTripAndDefaults() {
        val f = SettingsFile(File(tmp.root, "s.properties"))
        assertEquals(SettingsFile.Values(true, false), f.read())
        f.write(SettingsFile.Values(false, true))
        assertEquals(SettingsFile.Values(false, true), SettingsFile(File(tmp.root, "s.properties")).read())
    }

    @Test fun wrappedKeyFileRoundTrip() {
        val f = WrappedKeyFile(File(tmp.root, "k"))
        assertEquals(null, f.read())
        f.write(WrapMode.PlainAes, byteArrayOf(1, 2, 3))
        val c = f.read()!!
        assertEquals(WrapMode.PlainAes, c.mode)
        assertEquals(listOf<Byte>(1, 2, 3), c.wrapped.toList())
    }

}
