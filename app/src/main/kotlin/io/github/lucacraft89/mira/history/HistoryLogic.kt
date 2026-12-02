// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.scan.DockModels
import io.github.lucacraft89.mira.scan.TypeLabel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

// Pure, Android-free logic for the History feature. Everything here is unit-tested.

// ---------------------------------------------------------------------------------------------------------------
// Row display model
// ---------------------------------------------------------------------------------------------------------------

/** What one list row shows. Never contains a Wi-Fi password. */
data class HistoryRowModel(
    val id: Long,
    val typeLabel: TypeLabel,
    /** The user's own name if set, else the main text (Wi-Fi: SSID, URL: registrable domain). */
    val title: String,
    /** Secondary line: the main text when [title] is a custom name, else e.g. the full URL. */
    val subtitle: String?,
    val pinned: Boolean,
    /** Source == Created. */
    val created: Boolean,
    val hasCustomTitle: Boolean,
    /** Link warnings or a blocked link scheme. */
    val hasWarning: Boolean,
    val lastSeenMs: Long,
    val timesSeen: Int,
)

object HistoryRows {
    const val MAX_LINE_CHARS = 160

    fun build(
        entry: HistoryEntry,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): HistoryRowModel {
        val content = ContentParser.parse(entry.text, entry.format)
        val dock = DockModels.build(content, zone = zone, locale = locale)
        val custom = entry.title?.let { singleLine(it) }?.takeIf { it.isNotEmpty() }
        val main = singleLine(dock.title)
        val dockSubtitle = dock.subtitle?.let { singleLine(it) }?.takeIf { it.isNotEmpty() }
        return HistoryRowModel(
            id = entry.id,
            typeLabel = dock.typeLabel,
            title = custom ?: main,
            subtitle = if (custom != null) main.takeIf { it.isNotEmpty() } else dockSubtitle,
            pinned = entry.pinned,
            created = entry.source == HistorySource.Created,
            hasCustomTitle = custom != null,
            hasWarning = dock.warnings.isNotEmpty() || dock.isBlocked,
            lastSeenMs = entry.lastSeenMs,
            timesSeen = entry.timesSeen,
        )
    }

    private val WHITESPACE = Regex("\\s+")

    /** Collapses whitespace/newlines and caps the length so a list row stays compact. */
    fun singleLine(s: String, max: Int = MAX_LINE_CHARS): String {
        val t = s.trim().replace(WHITESPACE, " ")
        return if (t.length <= max) t else t.take(max - 1).trimEnd() + "…"
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Day grouping
// ---------------------------------------------------------------------------------------------------------------

sealed interface SectionKey {
    data object Pinned : SectionKey
    data class Day(val date: LocalDate) : SectionKey
}

data class HistorySection(val key: SectionKey, val rows: List<HistoryRowModel>)

enum class DayKind { TODAY, YESTERDAY, OTHER }

object HistoryGrouping {
    /** Pinned rows form one section on top (newest first); the rest are grouped by local day, newest first. */
    fun group(rows: List<HistoryRowModel>, zone: ZoneId): List<HistorySection> {
        val order = compareByDescending<HistoryRowModel> { it.lastSeenMs }.thenByDescending { it.id }
        val pinned = rows.filter { it.pinned }.sortedWith(order)
        val sections = ArrayList<HistorySection>()
        if (pinned.isNotEmpty()) sections += HistorySection(SectionKey.Pinned, pinned)
        val byDay = LinkedHashMap<LocalDate, MutableList<HistoryRowModel>>()
        for (row in rows.filterNot { it.pinned }.sortedWith(order)) {
            byDay.getOrPut(dayOf(row.lastSeenMs, zone)) { ArrayList() } += row
        }
        byDay.forEach { (date, list) -> sections += HistorySection(SectionKey.Day(date), list) }
        return sections
    }

    fun dayOf(epochMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    fun dayKind(date: LocalDate, today: LocalDate): DayKind = when (date) {
        today -> DayKind.TODAY
        today.minusDays(1) -> DayKind.YESTERDAY
        else -> DayKind.OTHER
    }

    /** Locale-aware header for [DayKind.OTHER] days, e.g. "Tuesday, 3 November 2026". */
    fun formatDate(date: LocalDate, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).format(date)

    fun formatDateShort(date: LocalDate, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)

    fun formatDateTime(epochMs: Long, zone: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
            .format(Instant.ofEpochMilli(epochMs).atZone(zone))
}

// ---------------------------------------------------------------------------------------------------------------
// Relative time
// ---------------------------------------------------------------------------------------------------------------

sealed interface RelativeTime {
    data object JustNow : RelativeTime
    data class Minutes(val n: Int) : RelativeTime
    data class Hours(val n: Int) : RelativeTime
    data class Days(val n: Int) : RelativeTime
    data class Date(val date: LocalDate) : RelativeTime
}

object RelativeTimes {
    const val MAX_RELATIVE_DAYS = 6
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    fun of(thenMs: Long, nowMs: Long, zone: ZoneId): RelativeTime {
        val diff = nowMs - thenMs
        return when {
            diff < MINUTE -> RelativeTime.JustNow // also covers clock skew (timestamps in the future)
            diff < HOUR -> RelativeTime.Minutes((diff / MINUTE).toInt())
            diff < DAY -> RelativeTime.Hours((diff / HOUR).toInt())
            else -> {
                val then = HistoryGrouping.dayOf(thenMs, zone)
                val days = ChronoUnit.DAYS.between(then, HistoryGrouping.dayOf(nowMs, zone)).coerceAtLeast(1).toInt()
                if (days <= MAX_RELATIVE_DAYS) RelativeTime.Days(days) else RelativeTime.Date(then)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------------------------------------------

object SearchQuery {
    const val DEBOUNCE_MS = 250L
    const val MAX_LENGTH = 100
    private val WHITESPACE = Regex("\\s+")

    /** Trims, collapses whitespace and caps the length. Blank means "everything". */
    fun normalize(raw: String): String = raw.trim().replace(WHITESPACE, " ").take(MAX_LENGTH).trim()

    /**
     * Debounces typing but lets a cleared field through at once, so the full list comes back instantly.
     * Emits only distinct normalised queries.
     */
    @OptIn(FlowPreview::class)
    fun debounced(source: Flow<String>, debounceMs: Long = DEBOUNCE_MS): Flow<String> =
        source
            .debounce { if (normalize(it).isEmpty()) 0L else debounceMs }
            .map { normalize(it) }
            .distinctUntilChanged()
}

// ---------------------------------------------------------------------------------------------------------------
// Swipe-to-delete with undo
// ---------------------------------------------------------------------------------------------------------------

/**
 * A swipe hides the row at once but only deletes from the store when the undo window ends (the store has no
 * "re-insert" call, so deleting early could not be undone faithfully). One deletion is pending at a time:
 * starting another commits the earlier one immediately.
 */
data class DeleteUndoState(val pendingId: Long? = null) {
    data class Step(val state: DeleteUndoState, val commitId: Long?)

    fun begin(id: Long): Step = Step(DeleteUndoState(id), commitId = pendingId?.takeIf { it != id })

    /** Snackbar action pressed: the row comes back. No-op if [id] is not the pending one. */
    fun undo(id: Long): DeleteUndoState = if (pendingId == id) DeleteUndoState() else this

    /** Undo window ended (or the screen is going away): delete for real. No-op if [id] is not the pending one. */
    fun commit(id: Long): Step = if (pendingId == id) Step(DeleteUndoState(), id) else Step(this, null)

    fun commitAny(): Step = pendingId?.let { Step(DeleteUndoState(), it) } ?: Step(this, null)
}

// ---------------------------------------------------------------------------------------------------------------
// Export password
// ---------------------------------------------------------------------------------------------------------------

enum class PasswordStrength { EMPTY, WEAK, FAIR, STRONG }

enum class PasswordIssue { TOO_SHORT, MISMATCH }

object PasswordPolicy {
    const val MIN_LENGTH = 8

    fun strength(pw: CharSequence): PasswordStrength {
        if (pw.isEmpty()) return PasswordStrength.EMPTY
        val classes = listOf(
            pw.any { it.isLowerCase() },
            pw.any { it.isUpperCase() },
            pw.any { it.isDigit() },
            pw.any { !it.isLetterOrDigit() },
        ).count { it }
        val distinct = pw.toString().toSet().size
        return when {
            pw.length < MIN_LENGTH || distinct <= 2 -> PasswordStrength.WEAK
            (pw.length >= 16 && distinct >= 8) || (pw.length >= 12 && classes >= 3) -> PasswordStrength.STRONG
            pw.length >= 10 && classes >= 2 -> PasswordStrength.FAIR
            else -> PasswordStrength.WEAK
        }
    }

    fun check(pw: CharSequence, confirm: CharSequence): PasswordIssue? = when {
        pw.length < MIN_LENGTH -> PasswordIssue.TOO_SHORT
        pw.toString() != confirm.toString() -> PasswordIssue.MISMATCH
        else -> null
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Transfer helpers
// ---------------------------------------------------------------------------------------------------------------

object TransferNames {
    const val MIME_ENCRYPTED = "application/octet-stream"
    const val MIME_PLAIN = "application/json"
    const val MIME_CSV = "text/csv"

    fun csvFileName(date: LocalDate): String = "mira-history-$date.csv"

    fun exportFileName(plain: Boolean, date: LocalDate): String =
        "mira-history-$date" + if (plain) ".json" else ".mira"
}

/** Auto-lock policy, kept pure so it can be tested. */
object AutoLockPolicy {
    /** A rotation / theme change stops the activity too, but must not lock the history. */
    fun shouldLockOnStop(changingConfigurations: Boolean): Boolean = !changingConfigurations
}
