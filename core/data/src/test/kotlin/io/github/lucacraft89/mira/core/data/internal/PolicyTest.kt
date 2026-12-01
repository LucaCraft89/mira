// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.data.NewHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {
    private fun item(text: String, type: String = "PLAIN_TEXT") =
        NewHistoryItem(text, "QR_CODE", type, HistorySource.Scanned, 1L)

    @Test fun rejectsFidoCaseInsensitive() {
        assertTrue(RecordPolicy.isRejected(item("FIDO:/123456")))
        assertTrue(RecordPolicy.isRejected(item("fido:/123456")))
        assertTrue(RecordPolicy.isRejected(item("  Fido:/abc")))
    }

    @Test fun rejectsOtpauthVariants() {
        assertTrue(RecordPolicy.isRejected(item("otpauth://totp/x?secret=ABC")))
        assertTrue(RecordPolicy.isRejected(item("OTPAUTH://hotp/x")))
        assertTrue(RecordPolicy.isRejected(item("otpauth-migration://offline?data=AAA")))
    }

    @Test fun rejectsByTypeToo() {
        assertTrue(RecordPolicy.isRejected(item("whatever", "OTP")))
        assertTrue(RecordPolicy.isRejected(item("whatever", "passkey")))
    }

    @Test fun acceptsNormalContent() {
        assertFalse(RecordPolicy.isRejected(item("https://example.com")))
        assertFalse(RecordPolicy.isRejected(item("FIDO is a standard")))
        assertFalse(RecordPolicy.isRejected(item("WIFI:S:x;P:y;;", "WIFI")))
    }

    @Test fun wifiRawTextIsNeverIndexed() {
        val f = FtsPolicy.indexedFields("WIFI", "WIFI:T:WPA;S:HomeNet;P:hunter2;;", "My router", "n")
        assertEquals("HomeNet", f.text)
        assertFalse(f.text.contains("hunter2"))
        assertEquals("My router", f.title)
        assertEquals("n", f.notes)
    }

    @Test fun wifiDetectedByPrefixEvenIfTypeWrong() {
        val f = FtsPolicy.indexedFields("PLAIN_TEXT", "wifi:S:Net;P:secretpw;;", null, null)
        assertEquals("Net", f.text)
    }

    @Test fun wifiWithoutSsidIndexesNothing() {
        assertEquals("", FtsPolicy.indexedFields("WIFI", "WIFI:T:WPA;P:secretpw;;", null, null).text)
    }

    @Test fun ssidEscapesAndOrdering() {
        assertEquals("a;b:c", FtsPolicy.wifiSsid("WIFI:P:pw;S:a\\;b\\:c;T:WPA;;"))
        assertEquals("Net", FtsPolicy.wifiSsid("WIFI:S:Net;;"))
        assertNull(FtsPolicy.wifiSsid("https://x"))
    }

    @Test fun nonSensitiveIndexedVerbatim() {
        val f = FtsPolicy.indexedFields("URL", "https://example.com/p", null, null)
        assertEquals("https://example.com/p", f.text)
    }

    @Test fun ftsQuerySanitised() {
        assertNull(FtsQuery.build("   "))
        assertNull(FtsQuery.build("\"*()"))
        assertEquals("\"foo\"* \"bar\"*", FtsQuery.build("foo  bar"))
        assertEquals("\"ORNOT\"*", FtsQuery.build("OR-NOT\""))
    }

    private fun e(
        last: Long, first: Long = last, pinned: Boolean = false, title: String? = null, notes: String? = null,
        seen: Int = 1,
    ) = HistoryEntry(1, "t", "QR_CODE", "URL", HistorySource.Scanned, title, notes, pinned, first, last, seen)

    @Test fun scanBumpsTimestampAndCounter() {
        val r = HistoryMerge.bumpOnScan(e(100, 50, seen = 2), 200)
        assertEquals(200L, r.lastSeenMs)
        assertEquals(50L, r.firstSeenMs)
        assertEquals(3, r.timesSeen)
    }

    @Test fun lateArrivingOlderScanKeepsNewerLastSeen() {
        val r = HistoryMerge.bumpOnScan(e(300, 300), 100)
        assertEquals(300L, r.lastSeenMs)
        assertEquals(100L, r.firstSeenMs)
    }

    @Test fun mergeKeepsNewerLastSeenOrsPinnedKeepsTitleNotes() {
        val stored = e(100, 10, pinned = false, title = "mine", notes = null, seen = 2)
        val imported = e(500, 5, pinned = true, title = null, notes = "n", seen = 7)
        val m = HistoryMerge.mergeImported(stored, imported)
        assertEquals(500L, m.lastSeenMs)
        assertEquals(5L, m.firstSeenMs)
        assertTrue(m.pinned)
        assertEquals("mine", m.title)
        assertEquals("n", m.notes)
        assertEquals(7, m.timesSeen)
        assertEquals(1L, m.id)
    }

    @Test fun mergeNewerEntrysTitleWins() {
        val m = HistoryMerge.mergeImported(e(100, title = "old"), e(200, title = "new"))
        assertEquals("new", m.title)
        val m2 = HistoryMerge.mergeImported(e(300, title = "kept"), e(200, title = "other"))
        assertEquals("kept", m2.title)
    }

    @Test fun mergeNeverUnpins() {
        assertTrue(HistoryMerge.mergeImported(e(100, pinned = true), e(200, pinned = false)).pinned)
    }
}
