// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.scan.TypeLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class HistoryLogicTest {
    private val utc: ZoneId = ZoneOffset.UTC
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    private fun ms(y: Int, m: Int, d: Int, h: Int = 12, mi: Int = 0, zone: ZoneId = utc): Long =
        LocalDateTime.of(y, m, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun entry(
        id: Long,
        text: String,
        last: Long,
        title: String? = null,
        pinned: Boolean = false,
        source: HistorySource = HistorySource.Scanned,
        format: String = "QRCode",
        times: Int = 1,
    ) = HistoryEntry(id, text, format, "X", source, title, null, pinned, last - day, last, times)

    private fun row(
        id: Long,
        last: Long,
        pinned: Boolean = false,
    ) = HistoryRows.build(entry(id, "text $id", last, pinned = pinned), utc)

    // --- row model ----------------------------------------------------------------------------------------

    @Test
    fun urlRowShowsRegistrableDomainAndFullUrl() {
        val r = HistoryRows.build(entry(1, "https://www.example.co.uk/menu?table=4", 0), utc)
        assertEquals("example.co.uk", r.title)
        assertEquals("https://www.example.co.uk/menu?table=4", r.subtitle)
        assertEquals(TypeLabel.LINK, r.typeLabel)
        assertFalse(r.hasCustomTitle)
    }

    @Test
    fun wifiRowShowsSsidOnlyNeverThePassword() {
        val r = HistoryRows.build(entry(1, "WIFI:T:WPA;S:Cafe Mira;P:correct-horse;;", 0), utc)
        assertEquals("Cafe Mira", r.title)
        assertNull(r.subtitle)
        assertEquals(TypeLabel.WIFI, r.typeLabel)
        assertFalse(r.toString().contains("correct-horse"))
    }

    @Test
    fun wifiRowWithCustomTitleKeepsPasswordOut() {
        val r = HistoryRows.build(entry(1, "WIFI:T:WPA;S:Cafe Mira;P:correct-horse;;", 0, title = "Cafe"), utc)
        assertEquals("Cafe", r.title)
        assertEquals("Cafe Mira", r.subtitle)
        assertTrue(r.hasCustomTitle)
        assertFalse(r.toString().contains("correct-horse"))
    }

    @Test
    fun customTitleWinsAndMainTextBecomesSubtitle() {
        val r = HistoryRows.build(entry(1, "https://example.com/x", 0, title = "  My   link "), utc)
        assertEquals("My link", r.title)
        assertEquals("example.com", r.subtitle)
    }

    @Test
    fun blankTitleIsIgnored() {
        val r = HistoryRows.build(entry(1, "https://example.com/x", 0, title = "   "), utc)
        assertEquals("example.com", r.title)
        assertFalse(r.hasCustomTitle)
    }

    @Test
    fun createdSourceSetsTag() {
        assertTrue(HistoryRows.build(entry(1, "hello", 0, source = HistorySource.Created), utc).created)
        assertFalse(HistoryRows.build(entry(1, "hello", 0), utc).created)
    }

    @Test
    fun pinnedAndTimesSeenCarryOver() {
        val r = HistoryRows.build(entry(7, "hello", 99, pinned = true, times = 4), utc)
        assertTrue(r.pinned)
        assertEquals(4, r.timesSeen)
        assertEquals(99L, r.lastSeenMs)
        assertEquals(7L, r.id)
    }

    @Test
    fun longMultilineTextIsCollapsedToOneBoundedLine() {
        val text = "line one\n\nline   two " + "x".repeat(500)
        val r = HistoryRows.build(entry(1, text, 0), utc)
        assertFalse(r.title.contains('\n'))
        assertTrue(r.title.startsWith("line one line two"))
        assertTrue(r.title.length <= HistoryRows.MAX_LINE_CHARS)
        assertTrue(r.title.endsWith("…"))
    }

    @Test
    fun barcodeRowShowsNumber() {
        val r = HistoryRows.build(entry(1, "4006381333931", 0, format = "EAN13"), utc)
        assertEquals("4006381333931", r.title)
        assertEquals(TypeLabel.BARCODE, r.typeLabel)
    }

    @Test
    fun riskyLinkIsFlagged() {
        assertTrue(HistoryRows.build(entry(1, "http://192.168.1.1/login", 0), utc).hasWarning)
        assertTrue(HistoryRows.build(entry(1, "https://bit.ly/abc", 0), utc).hasWarning)
        assertFalse(HistoryRows.build(entry(1, "https://example.com", 0), utc).hasWarning)
    }

    @Test
    fun singleLineHelper() {
        assertEquals("a b c", HistoryRows.singleLine("  a\n b\tc  "))
        assertEquals("abcd…", HistoryRows.singleLine("abcdefgh", max = 5))
        assertEquals("abcde", HistoryRows.singleLine("abcde", max = 5))
    }

    // --- grouping -----------------------------------------------------------------------------------------

    @Test
    fun groupsByDayNewestFirst() {
        val a = row(1, ms(2026, 12, 1, 9))
        val b = row(2, ms(2026, 12, 1, 18))
        val c = row(3, ms(2026, 11, 30, 23))
        val sections = HistoryGrouping.group(listOf(a, c, b), utc)
        assertEquals(2, sections.size)
        assertEquals(SectionKey.Day(LocalDate.of(2026, 12, 1)), sections[0].key)
        assertEquals(listOf(2L, 1L), sections[0].rows.map { it.id })
        assertEquals(SectionKey.Day(LocalDate.of(2026, 11, 30)), sections[1].key)
        assertEquals(listOf(3L), sections[1].rows.map { it.id })
    }

    @Test
    fun pinnedRowsFormOneSectionOnTopAndAreNotRepeated() {
        val pinnedOld = row(1, ms(2026, 10, 1), pinned = true)
        val pinnedNew = row(2, ms(2026, 11, 1), pinned = true)
        val today = row(3, ms(2026, 12, 1))
        val sections = HistoryGrouping.group(listOf(today, pinnedOld, pinnedNew), utc)
        assertEquals(SectionKey.Pinned, sections[0].key)
        assertEquals(listOf(2L, 1L), sections[0].rows.map { it.id })
        assertEquals(2, sections.size)
        assertEquals(listOf(3L), sections[1].rows.map { it.id })
    }

    @Test
    fun groupingEmptyAndOnlyPinned() {
        assertTrue(HistoryGrouping.group(emptyList(), utc).isEmpty())
        val s = HistoryGrouping.group(listOf(row(1, 0, pinned = true)), utc)
        assertEquals(1, s.size)
        assertEquals(SectionKey.Pinned, s[0].key)
    }

    @Test
    fun equalTimestampsAreOrderedByIdDescending() {
        val t = ms(2026, 12, 1)
        val s = HistoryGrouping.group(listOf(row(1, t), row(3, t), row(2, t)), utc)
        assertEquals(listOf(3L, 2L, 1L), s.single().rows.map { it.id })
    }

    @Test
    fun dayBoundaryFollowsTheTimeZone() {
        // 23:30 UTC on Dec 1 is already Dec 2 in Rome (UTC+1).
        val t = ms(2026, 12, 1, 23, 30)
        val rome = ZoneId.of("Europe/Rome")
        assertEquals(LocalDate.of(2026, 12, 1), HistoryGrouping.dayOf(t, utc))
        assertEquals(LocalDate.of(2026, 12, 2), HistoryGrouping.dayOf(t, rome))
        val s = HistoryGrouping.group(listOf(row(1, t)), rome)
        assertEquals(SectionKey.Day(LocalDate.of(2026, 12, 2)), s.single().key)
    }

    @Test
    fun dayKinds() {
        val today = LocalDate.of(2026, 12, 1)
        assertEquals(DayKind.TODAY, HistoryGrouping.dayKind(today, today))
        assertEquals(DayKind.YESTERDAY, HistoryGrouping.dayKind(today.minusDays(1), today))
        assertEquals(DayKind.OTHER, HistoryGrouping.dayKind(today.minusDays(2), today))
        // A future date (clock skew) is not "today".
        assertEquals(DayKind.OTHER, HistoryGrouping.dayKind(today.plusDays(1), today))
    }

    @Test
    fun dayKindAcrossMonthAndYearBoundary() {
        assertEquals(DayKind.YESTERDAY, HistoryGrouping.dayKind(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1)))
        assertEquals(DayKind.YESTERDAY, HistoryGrouping.dayKind(LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 1)))
    }

    @Test
    fun dateHeadersAreLocaleAware() {
        val d = LocalDate.of(2026, 11, 3)
        val en = HistoryGrouping.formatDate(d, Locale.US)
        val it = HistoryGrouping.formatDate(d, Locale.ITALY)
        assertTrue(en, en.contains("2026") && en.contains("November"))
        assertTrue(it, it.contains("2026") && it.contains("novembre"))
    }

    // --- relative time ------------------------------------------------------------------------------------

    @Test
    fun relativeTimeBuckets() {
        val now = ms(2026, 12, 1, 12)
        assertEquals(RelativeTime.JustNow, RelativeTimes.of(now, now, utc))
        assertEquals(RelativeTime.JustNow, RelativeTimes.of(now - 59_999, now, utc))
        assertEquals(RelativeTime.Minutes(1), RelativeTimes.of(now - min, now, utc))
        assertEquals(RelativeTime.Minutes(59), RelativeTimes.of(now - 59 * min - 59_000, now, utc))
        assertEquals(RelativeTime.Hours(1), RelativeTimes.of(now - hour, now, utc))
        assertEquals(RelativeTime.Hours(23), RelativeTimes.of(now - 23 * hour - 59 * min, now, utc))
    }

    @Test
    fun relativeTimeDaysThenDate() {
        val now = ms(2026, 12, 8, 12)
        assertEquals(RelativeTime.Days(1), RelativeTimes.of(now - day, now, utc))
        assertEquals(RelativeTime.Days(6), RelativeTimes.of(ms(2026, 12, 2, 12), now, utc))
        assertEquals(RelativeTime.Date(LocalDate.of(2026, 12, 1)), RelativeTimes.of(ms(2026, 12, 1, 12), now, utc))
        assertEquals(RelativeTime.Date(LocalDate.of(2025, 1, 5)), RelativeTimes.of(ms(2025, 1, 5), now, utc))
    }

    @Test
    fun relativeTimeFutureTimestampIsJustNow() {
        val now = ms(2026, 12, 1)
        assertEquals(RelativeTime.JustNow, RelativeTimes.of(now + 5 * hour, now, utc))
    }

    @Test
    fun relativeTimeNeverShowsZeroDays() {
        // Exactly 24h apart across a 25h DST day could land on the same local date: still at least 1 day.
        val zone = ZoneId.of("Europe/Rome")
        val then = ms(2026, 10, 25, 0, 30, zone) // DST ends 2026-10-25 (25h day)
        val r = RelativeTimes.of(then, then + day, zone)
        assertTrue(r.toString(), r is RelativeTime.Days && r.n >= 1)
    }

    // --- search -------------------------------------------------------------------------------------------

    @Test
    fun normalizeQuery() {
        assertEquals("", SearchQuery.normalize("   "))
        assertEquals("a b", SearchQuery.normalize("  a \t\n b  "))
        assertEquals(SearchQuery.MAX_LENGTH, SearchQuery.normalize("x".repeat(500)).length)
    }

    @Test
    fun debounceCollapsesRapidTypingAndPassesClearImmediately() = runBlocking {
        val source = flow {
            emit("")
            delay(10)
            emit("h")
            delay(10)
            emit("he")
            delay(10)
            emit("hello ")
            delay(300) // settles
            emit("")   // cleared: no waiting
            delay(300)
        }
        val out = SearchQuery.debounced(source, debounceMs = 100).toList()
        assertEquals(listOf("", "hello", ""), out)
    }

    @Test
    fun debounceDropsDuplicatesAfterNormalising() = runBlocking {
        val source = flow {
            emit("abc")
            delay(200)
            emit("abc  ")
            delay(200)
            emit("  abc")
            delay(200)
        }
        assertEquals(listOf("abc"), SearchQuery.debounced(source, debounceMs = 50).toList())
    }

    @Test
    fun clearingWhileATermIsPendingCancelsIt() = runBlocking {
        val source = flow {
            emit("")
            delay(10)
            emit("abc")
            delay(10)
            emit("")
            delay(300)
        }
        assertEquals(listOf(""), SearchQuery.debounced(source, debounceMs = 150).toList())
    }

    // --- undo ---------------------------------------------------------------------------------------------

    @Test
    fun undoRestoresWithoutCommitting() {
        val s0 = DeleteUndoState()
        val step = s0.begin(5)
        assertEquals(5L, step.state.pendingId)
        assertNull(step.commitId)
        val s2 = step.state.undo(5)
        assertNull(s2.pendingId)
        assertNull(s2.commit(5).commitId)
    }

    @Test
    fun commitDeletesPending() {
        val step = DeleteUndoState().begin(5).state.commit(5)
        assertEquals(5L, step.commitId)
        assertNull(step.state.pendingId)
    }

    @Test
    fun secondSwipeCommitsTheFirstImmediately() {
        val first = DeleteUndoState().begin(1).state
        val second = first.begin(2)
        assertEquals(1L, second.commitId)
        assertEquals(2L, second.state.pendingId)
        // The first snackbar's late "dismissed" callback must not commit the second row.
        val late = second.state.commit(1)
        assertNull(late.commitId)
        assertEquals(2L, late.state.pendingId)
        // ...nor may a late undo of the first row bring back the second.
        assertEquals(2L, second.state.undo(1).pendingId)
    }

    @Test
    fun swipingTheSameRowTwiceDoesNotCommitIt() {
        val first = DeleteUndoState().begin(1).state
        assertNull(first.begin(1).commitId)
    }

    @Test
    fun commitAnyFlushesOnScreenExit() {
        assertNull(DeleteUndoState().commitAny().commitId)
        val step = DeleteUndoState(pendingId = 9).commitAny()
        assertEquals(9L, step.commitId)
        assertNull(step.state.pendingId)
    }

    // --- password -----------------------------------------------------------------------------------------

    @Test
    fun passwordStrength() {
        assertEquals(PasswordStrength.EMPTY, PasswordPolicy.strength(""))
        assertEquals(PasswordStrength.WEAK, PasswordPolicy.strength("abc123"))
        assertEquals(PasswordStrength.WEAK, PasswordPolicy.strength("aaaaaaaaaaaaaaaa"))
        assertEquals(PasswordStrength.WEAK, PasswordPolicy.strength("abcdefgh"))
        assertEquals(PasswordStrength.FAIR, PasswordPolicy.strength("abcdefgh12"))
        assertEquals(PasswordStrength.STRONG, PasswordPolicy.strength("Tr0ub4dor&3xyz!"))
        assertEquals(PasswordStrength.STRONG, PasswordPolicy.strength("correcthorsebatterystaple"))
    }

    @Test
    fun passwordCheck() {
        assertEquals(PasswordIssue.TOO_SHORT, PasswordPolicy.check("short", "short"))
        assertEquals(PasswordIssue.MISMATCH, PasswordPolicy.check("longenough1", "longenough2"))
        assertNull(PasswordPolicy.check("longenough1", "longenough1"))
        assertEquals(PasswordIssue.TOO_SHORT, PasswordPolicy.check("", ""))
    }

    // --- transfer + lock policy ---------------------------------------------------------------------------

    @Test
    fun exportFileNames() {
        val d = LocalDate.of(2026, 12, 1)
        assertEquals("mira-history-2026-12-01.mira", TransferNames.exportFileName(plain = false, date = d))
        assertEquals("mira-history-2026-12-01.json", TransferNames.exportFileName(plain = true, date = d))
        assertEquals("mira-history-2026-12-01.csv", TransferNames.csvFileName(d))
    }

    @Test
    fun rotationDoesNotLock() {
        assertTrue(AutoLockPolicy.shouldLockOnStop(changingConfigurations = false))
        assertFalse(AutoLockPolicy.shouldLockOnStop(changingConfigurations = true))
    }
}
