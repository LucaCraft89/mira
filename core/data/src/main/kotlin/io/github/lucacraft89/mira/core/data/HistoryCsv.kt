// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import java.time.Instant
import java.time.format.DateTimeFormatter

/** The history as a [CsvFormat] table (see there for quoting and the spreadsheet-formula guard). */
object HistoryCsv {
    val HEADER = listOf("content", "type", "format", "source", "title", "notes", "pinned", "times_seen", "first_seen_utc", "last_seen_utc")

    fun encode(entries: List<HistoryEntry>): ByteArray = CsvFormat.encode(
        HEADER,
        entries.map { e ->
            listOf(
                e.text, e.type, e.format, e.source.name.lowercase(), e.title.orEmpty(), e.notes.orEmpty(),
                e.pinned.toString(), e.timesSeen.toString(), iso(e.firstSeenMs), iso(e.lastSeenMs),
            )
        },
    )

    private fun iso(ms: Long): String = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))
}
