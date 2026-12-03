// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lucacraft89.mira.core.data.internal.AndroidKeyProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Real Room + SQLCipher + Keystore path in lock-disabled mode (no authentication prompt is needed, so it
 * can run unattended). The auth-bound unlock path (BiometricPrompt) needs a human and is not covered here.
 */
@RunWith(AndroidJUnit4::class)
class HistoryStoreInstrumentedTest {
    private lateinit var ctx: Context
    private lateinit var store: HistoryStore

    @Before fun setUp() {
        ctx = InstrumentationRegistry.getInstrumentation().targetContext
        wipe()
        // Pre-seed "lock disabled" so the store opens without BiometricPrompt.
        File(ctx.noBackupFilesDir, "history-settings.properties").writeText("lockEnabled=false\nrecordingPaused=false\n")
        store = createHistoryStore(ctx)
    }

    @After fun tearDown() = wipe()

    private fun wipe() {
        ctx.deleteDatabase("mira-history.db")
        ctx.noBackupFilesDir.listFiles { f -> f.name.startsWith("history") }?.forEach { it.deleteRecursively() }
        AndroidKeyProvider(ctx).apply { deleteAuthKeys(); deletePlainKey(); deleteLogKey() }
    }

    private fun item(text: String, type: String = "URL", at: Long = 1000, source: HistorySource = HistorySource.Scanned) =
        NewHistoryItem(text, "QR_CODE", type, source, at)

    private suspend fun all() = store.entries().first { true }

    @Test fun startsUnlockedWhenLockDisabled() {
        assertEquals(LockState.Unlocked, store.lockState.value)
        assertFalse(store.lockEnabled.value)
        assertEquals(null, store.beginUnlock())
    }

    @Test fun recordDedupsAndBumps() = runBlocking<Unit> {
        store.record(item("https://a.example", at = 100))
        store.record(item("https://a.example", at = 300))
        val e = all().single()
        assertEquals(300L, e.lastSeenMs)
        assertEquals(100L, e.firstSeenMs)
        assertEquals(2, e.timesSeen)
    }

    @Test fun pinnedFirstThenNewest() = runBlocking<Unit> {
        store.record(item("old", at = 1))
        store.record(item("mid", at = 2))
        store.record(item("new", at = 3))
        val old = all().first { it.text == "old" }
        store.setPinned(old.id, true)
        assertEquals(listOf("old", "new", "mid"), all().map { it.text })
    }

    @Test fun neverStoresFidoOrOtpauthAndRespectsPause() = runBlocking<Unit> {
        store.record(item("FIDO:/123"))
        store.record(item("otpauth://totp/x?secret=A"))
        store.record(item("otpauth-migration://offline?data=A"))
        assertTrue(all().isEmpty())
        store.setRecordingPaused(true)
        store.record(item("https://paused.example"))
        assertTrue(all().isEmpty())
        store.setRecordingPaused(false)
        store.record(item("https://ok.example"))
        assertEquals(1, all().size)
    }

    @Test fun searchFindsTitleNotesAndSsidButNeverWifiPassword() = runBlocking<Unit> {
        store.record(item("WIFI:T:WPA;S:HomeNet;P:hunter2;;", type = "WIFI"))
        store.record(item("https://example.com/path"))
        val wifi = all().first { it.type == "WIFI" }
        assertEquals(1, store.entries("HomeNet").first().size)
        assertTrue(store.entries("hunter2").first().isEmpty())
        assertTrue(store.entries("hunter").first().isEmpty())
        store.rename(wifi.id, "Router")
        store.setNotes(wifi.id, "guest zone")
        assertEquals(1, store.entries("rout").first().size)
        assertEquals(1, store.entries("guest").first().size)
        assertEquals(1, store.entries("exam path").first().size)
        // Hostile input must not break the MATCH syntax.
        store.entries("\"*(OR NOT").first()
    }

    @Test fun deleteAndClearAll() = runBlocking<Unit> {
        store.record(item("a")); store.record(item("b"))
        store.delete(all().first { it.text == "a" }.id)
        assertEquals(listOf("b"), all().map { it.text })
        store.clearAll()
        assertTrue(all().isEmpty())
        assertTrue(store.entries("b").first().isEmpty())
    }

    @Test fun dbFileIsNotPlainSqlite() = runBlocking<Unit> {
        store.record(item("https://very-recognisable.example"))
        all()
        val f = ctx.getDatabasePath("mira-history.db")
        assertTrue(f.exists())
        val head = f.inputStream().use { it.readNBytes(16) }
        assertFalse(String(head, Charsets.ISO_8859_1).startsWith("SQLite format 3"))
        assertFalse(f.readBytes().toString(Charsets.ISO_8859_1).contains("very-recognisable"))
    }

    @Test fun encryptedExportImportRoundTripAndWrongPassword() = runBlocking<Unit> {
        store.record(item("https://a.example", at = 5))
        store.record(item("WIFI:S:N;P:pw123;;", type = "WIFI", at = 6))
        store.setPinned(all().first { it.text.startsWith("https") }.id, true)
        val out = ByteArrayOutputStream()
        store.exportEncrypted("pass".toCharArray(), out)
        val bytes = out.toByteArray()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("pw123"))

        assertEquals(ImportResult.WrongPassword, store.import(ByteArrayInputStream(bytes), "bad".toCharArray()))
        assertEquals(ImportResult.Corrupt, store.import(ByteArrayInputStream(ByteArray(40) { 7 }), null))

        store.clearAll()
        assertEquals(ImportResult.Success(2, 0), store.import(ByteArrayInputStream(bytes), "pass".toCharArray()))
        assertEquals(ImportResult.Success(0, 2), store.import(ByteArrayInputStream(bytes), "pass".toCharArray()))
        assertTrue(all().first { it.text.startsWith("https") }.pinned)
        assertTrue(store.entries("hunter").first().isEmpty())
    }

    @Test fun plainExportImports() = runBlocking<Unit> {
        store.record(item("https://p.example"))
        val out = ByteArrayOutputStream()
        store.exportPlain(out)
        store.clearAll()
        assertEquals(ImportResult.Success(1, 0), store.import(ByteArrayInputStream(out.toByteArray()), null))
    }

    @Test fun lockEnabledAndPauseSurviveRestart() = runBlocking<Unit> {
        store.setRecordingPaused(true)
        val again = createHistoryStore(ctx)
        assertTrue(again.recordingPaused.value)
        assertFalse(again.lockEnabled.value)
    }
}
