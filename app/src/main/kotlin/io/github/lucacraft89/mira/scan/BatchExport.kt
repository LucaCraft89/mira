// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.data.CsvFormat
import io.github.lucacraft89.mira.core.parser.ContentParser
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Text and CSV forms of a batch, kept pure so they can be unit tested. */
object BatchExport {
    val CSV_HEADER = listOf("content", "type", "format", "count", "first_scanned_utc")
    const val MIME_CSV = "text/csv"

    fun csv(entries: List<BatchEntry>): ByteArray = CsvFormat.encode(
        CSV_HEADER,
        entries.map { e ->
            listOf(
                e.text,
                ContentParser.parse(e.text, e.code.format).type.name,
                e.code.format,
                e.count.toString(),
                DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(e.firstAtMs)),
            )
        },
    )

    /** One code per line, in scan order, for copying or sharing. Line breaks inside a code are flattened to spaces. */
    fun text(entries: List<BatchEntry>): String =
        entries.joinToString("\n") { it.text.replace(Regex("\\s*[\r\n]+\\s*"), " ") }

    fun fileName(date: LocalDate): String = "mira-batch-$date.csv"
}
