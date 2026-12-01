// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.biometric.BiometricPrompt
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.data.ImportResult
import io.github.lucacraft89.mira.core.data.LockState
import io.github.lucacraft89.mira.core.data.NewHistoryItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Pins the behaviour the UI relies on, so FakeHistoryStore stays a faithful stand-in for previews and tests. */
class FakeHistoryStoreTest {
    private fun item(text: String, at: Long = 1_000, source: HistorySource = HistorySource.Scanned) =
        NewHistoryItem(text, "QRCode", "PLAIN_TEXT", source, at)

    @Test
    fun recordDedupsAndBumpsTimestamp() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("hello", 1_000))
        s.record(item("hello", 5_000))
        val e = s.entries().first().single()
        assertEquals(2, e.timesSeen)
        assertEquals(5_000L, e.lastSeenMs)
        assertEquals(1_000L, e.firstSeenMs)
    }

    @Test
    fun fidoAndOtpAreNeverStored() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("FIDO:/1234"))
        s.record(item("otpauth://totp/x?secret=ABC"))
        s.record(item("OTPAUTH-MIGRATION://offline?data=x"))
        assertTrue(s.entries().first().isEmpty())
    }

    @Test
    fun entriesAreEmptyWhileLockedAndRecordsGoToPendingLog() = runBlocking {
        val s = FakeHistoryStore(startLocked = true)
        assertEquals(LockState.Locked, s.lockState.value)
        s.record(item("scanned while locked"))
        assertTrue(s.entries().first().isEmpty())
        assertEquals(1, s.pendingCount)

        val cipher = s.beginUnlock()
        assertNotNull(cipher)
        s.finishUnlock(cipher!!)
        assertEquals(LockState.Unlocked, s.lockState.value)
        assertEquals(0, s.pendingCount)
        assertEquals(listOf("scanned while locked"), s.entries().first().map { it.text })
    }

    @Test
    fun beginUnlockIsNullWhenUnlockedOrLockDisabled() {
        assertNull(FakeHistoryStore(startLocked = false).beginUnlock())
        assertNull(FakeHistoryStore(startLocked = true, lockEnabled = false).beginUnlock())
    }

    @Test
    fun lockAndUnlockCycle() = runBlocking {
        val s = FakeHistoryStore(FakeHistoryStore.sampleEntries())
        s.lock()
        assertEquals(LockState.Locked, s.lockState.value)
        assertTrue(s.entries().first().isEmpty())
        assertNull(s.entry(1))
        s.finishUnlock(s.beginUnlock()!!)
        assertFalse(s.entries().first().isEmpty())
    }

    @Test
    fun lockIsIgnoredWhenDisabled() = runBlocking {
        val s = FakeHistoryStore(lockEnabled = false)
        s.lock()
        assertEquals(LockState.Unlocked, s.lockState.value)
    }

    @Test
    fun editsRefuseWhileLocked() = runBlocking {
        val s = FakeHistoryStore(FakeHistoryStore.sampleEntries(), startLocked = true)
        try {
            s.delete(1)
            fail("expected a refusal")
        } catch (e: IllegalStateException) {
            // expected
        }
        assertEquals(FakeHistoryStore.sampleEntries().size, s.snapshot().size)
    }

    @Test
    fun pinnedFirstThenNewest() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("old", 1_000))
        s.record(item("new", 9_000))
        s.record(item("pin me", 500))
        val pinId = s.entries().first().first { it.text == "pin me" }.id
        s.setPinned(pinId, true)
        assertEquals(listOf("pin me", "new", "old"), s.entries().first().map { it.text })
    }

    @Test
    fun searchMatchesTitleNotesAndText() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("https://example.com/alpha"))
        s.record(item("beta text"))
        val beta = s.entries().first().first { it.text == "beta text" }
        s.rename(beta.id, "Gamma name")
        s.setNotes(beta.id, "delta note")
        assertEquals(1, s.entries("alpha").first().size)
        assertEquals(1, s.entries("gamma").first().size)
        assertEquals(1, s.entries("DELTA").first().size)
        assertEquals(2, s.entries("").first().size)
        assertEquals(0, s.entries("zzz").first().size)
    }

    @Test
    fun wifiPasswordIsNotSearchable() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("WIFI:T:WPA;S:Cafe Mira;P:correct-horse;;"))
        assertEquals(1, s.entries("cafe").first().size)
        assertEquals(0, s.entries("horse").first().size)
    }

    @Test
    fun renameAndNotesAcceptNull() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("x"))
        val id = s.entries().first().single().id
        s.rename(id, "n")
        s.setNotes(id, "m")
        s.rename(id, null)
        s.setNotes(id, null)
        val e = s.entry(id)!!
        assertNull(e.title)
        assertNull(e.notes)
    }

    @Test
    fun deleteAndClearAll() = runBlocking {
        val s = FakeHistoryStore()
        s.record(item("a"))
        s.record(item("b"))
        val a = s.entries().first().first { it.text == "a" }
        s.delete(a.id)
        assertEquals(listOf("b"), s.entries().first().map { it.text })
        s.clearAll()
        assertTrue(s.entries().first().isEmpty())
    }

    @Test
    fun pausedRecordingStoresNothing() = runBlocking {
        val s = FakeHistoryStore()
        s.setRecordingPaused(true)
        s.record(item("x"))
        assertTrue(s.entries().first().isEmpty())
    }

    @Test
    fun encryptedExportRoundTripsAndChecksPassword() = runBlocking {
        val src = FakeHistoryStore(FakeHistoryStore.sampleEntries())
        val out = ByteArrayOutputStream()
        src.exportEncrypted("s3cret-pass".toCharArray(), out)

        val dst = FakeHistoryStore()
        assertEquals(ImportResult.WrongPassword, dst.import(ByteArrayInputStream(out.toByteArray()), null))
        assertEquals(ImportResult.WrongPassword, dst.import(ByteArrayInputStream(out.toByteArray()), "nope".toCharArray()))
        assertTrue(dst.snapshot().isEmpty())

        val ok = dst.import(ByteArrayInputStream(out.toByteArray()), "s3cret-pass".toCharArray())
        assertEquals(ImportResult.Success(added = src.snapshot().size, merged = 0), ok)
        assertEquals(src.snapshot().map { it.text }.toSet(), dst.snapshot().map { it.text }.toSet())
    }

    @Test
    fun plainExportImportMergesExisting() = runBlocking {
        val src = FakeHistoryStore(FakeHistoryStore.sampleEntries())
        val out = ByteArrayOutputStream()
        src.exportPlain(out)
        val dst = FakeHistoryStore(FakeHistoryStore.sampleEntries().take(2))
        val r = dst.import(ByteArrayInputStream(out.toByteArray()), null)
        assertEquals(ImportResult.Success(added = src.snapshot().size - 2, merged = 2), r)
    }

    @Test
    fun garbageImportIsCorrupt() = runBlocking {
        val s = FakeHistoryStore()
        assertEquals(ImportResult.Corrupt, s.import(ByteArrayInputStream("not a backup".toByteArray()), null))
        assertEquals(ImportResult.Corrupt, s.import(ByteArrayInputStream("MIRA-FAKE-PLAIN\nbroken,row".toByteArray()), null))
    }

    @Test
    fun sampleEntriesProduceRows() {
        val rows = FakeHistoryStore.sampleEntries().map { HistoryRows.build(it) }
        assertEquals(FakeHistoryStore.sampleEntries().size, rows.size)
        assertTrue(rows.any { it.pinned })
        assertTrue(rows.any { it.created })
        assertTrue(rows.none { it.title.contains("correct-horse") || it.subtitle.orEmpty().contains("correct-horse") })
    }

    // --- biometric error mapping --------------------------------------------------------------------------

    @Test
    fun biometricCancelCodesAreSilent() {
        assertTrue(HistoryBiometric.isUserCancel(BiometricPrompt.ERROR_USER_CANCELED))
        assertTrue(HistoryBiometric.isUserCancel(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertTrue(HistoryBiometric.isUserCancel(BiometricPrompt.ERROR_CANCELED))
        assertFalse(HistoryBiometric.isUserCancel(BiometricPrompt.ERROR_LOCKOUT))
        assertEquals(UnlockError.CANCELLED, HistoryBiometric.errorFor(BiometricPrompt.ERROR_USER_CANCELED))
        assertEquals(UnlockError.UNAVAILABLE, HistoryBiometric.errorFor(BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL))
        assertEquals(UnlockError.UNAVAILABLE, HistoryBiometric.errorFor(BiometricPrompt.ERROR_HW_NOT_PRESENT))
        assertEquals(UnlockError.FAILED, HistoryBiometric.errorFor(BiometricPrompt.ERROR_LOCKOUT))
    }
}
