// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchSessionTest {
    private fun code(t: String) = DockedCode(t, "QR_CODE")
    private val a = code("A")
    private val b = code("B")

    /** Feeds [codes] every 100 ms from [from] to [to] (inclusive) and returns everything that was added. */
    private fun BatchSession.feed(codes: List<DockedCode>, from: Long, to: Long, accept: (DockedCode) -> Boolean = { true }) =
        (from..to step 100).flatMap { onVisible(codes, it, accept) }

    @Test fun codeIsTakenOnlyAfterTheDwellTime() {
        val s = BatchSession()
        assertTrue(s.onVisible(listOf(a), 0).isEmpty())
        assertTrue(s.onVisible(listOf(a), 300).isEmpty())
        val added = s.onVisible(listOf(a), 400)
        assertEquals(listOf(BatchChange(BatchEntry(a, 1, 400), isNew = true)), added)
        assertEquals(1, s.state.distinct)
    }

    @Test fun aSingleMisreadFrameNeverLands() {
        val s = BatchSession()
        // Visible for the tracker's 300 ms linger only, then gone.
        assertTrue(s.feed(listOf(code("garbage")), 0, 300).isEmpty())
        assertTrue(s.state.entries.isEmpty())
    }

    @Test fun aGapRestartsTheDwellTimer() {
        val s = BatchSession()
        s.feed(listOf(a), 0, 300)
        // Gone 700 ms, back for 300 ms: still not confirmed.
        assertTrue(s.feed(listOf(a), 1000, 1300).isEmpty())
        assertEquals(1, s.feed(listOf(a), 1400, 1500).size)
    }

    @Test fun stayingInViewCountsOnce() {
        val s = BatchSession()
        s.countRepeatsOn()
        assertEquals(1, s.feed(listOf(a), 0, 5000).size)
        assertEquals(1, s.state.entries.single().count)
    }

    @Test fun repeatIsIgnoredByDefaultAndCountedWhenOn() {
        val s = BatchSession()
        s.feed(listOf(a), 0, 500)
        s.feed(emptyList(), 600, 2400)
        assertTrue("repeat ignored", s.feed(listOf(a), 2500, 3100).isEmpty())
        assertEquals(1, s.state.entries.single().count)

        s.countRepeatsOn()
        s.feed(emptyList(), 3200, 5000)
        val again = s.feed(listOf(a), 5100, 5700)
        assertEquals(1, again.size)
        assertFalse(again.single().isNew)
        assertEquals(2, s.state.entries.single().count)
        assertEquals(2, s.state.total)
        assertEquals(1, s.state.distinct)
    }

    @Test fun shortAbsenceDoesNotRearm() {
        val s = BatchSession()
        s.countRepeatsOn()
        s.feed(listOf(a), 0, 500)
        // Blocked by a hand for 1 s (< 1.5 s), then visible again.
        s.feed(emptyList(), 600, 1500)
        s.feed(listOf(a), 1600, 2400)
        assertEquals(1, s.state.entries.single().count)
    }

    @Test fun severalCodesAtOnceKeepScanOrder() {
        val s = BatchSession()
        s.feed(listOf(b), 0, 500)
        s.feed(listOf(a, b), 600, 1500)
        assertEquals(listOf("B", "A"), s.state.entries.map { it.text })
        assertEquals("A", s.state.last?.text)
    }

    @Test fun rejectedCodesAreNeverListedAndNotAskedAgainWhileInView() {
        val s = BatchSession()
        var asked = 0
        val otp = code("otpauth://totp/x?secret=ABC")
        s.feed(listOf(otp), 0, 3000) { asked++; false }
        assertTrue(s.state.entries.isEmpty())
        assertEquals(1, asked)
    }

    @Test fun removeAndClear() {
        val s = BatchSession()
        s.feed(listOf(a), 0, 500)
        s.feed(listOf(b), 600, 1200)
        s.remove("B")
        assertEquals(listOf("A"), s.state.entries.map { it.text })
        assertEquals("A", s.state.last?.text)
        s.clear()
        assertTrue(s.state.entries.isEmpty())
        assertNull(s.state.last)
        // After a clear the same code can be collected again immediately.
        assertEquals(1, s.feed(listOf(a), 1300, 1900).size)
    }

    private fun BatchSession.countRepeatsOn() = setCountRepeats(true)
}
