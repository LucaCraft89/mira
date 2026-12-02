// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * Spreadsheet-friendly export of the history: RFC 4180 quoting, CRLF line ends, UTF-8 with a byte-order mark (so Excel
 * does not read accents as mojibake).
 *
 * Values are attacker-controlled (they come from scanned codes), so a cell that a spreadsheet would run as a formula
 * (starting with `=`, `+`, `-`, `@`, tab or carriage return) gets a leading apostrophe, as OWASP recommends.
 */
object HistoryCsv {
    val HEADER = listOf("content", "type", "format", "source", "title", "notes", "pinned", "times_seen", "first_seen_utc", "last_seen_utc")

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun encode(entries: List<HistoryEntry>): ByteArray {
        val sb = StringBuilder()
        appendRow(sb, HEADER)
        for (e in entries) {
            appendRow(
                sb,
                listOf(
                    guardFormula(e.text), e.type, e.format, e.source.name.lowercase(),
                    guardFormula(e.title.orEmpty()), guardFormula(e.notes.orEmpty()),
                    e.pinned.toString(), e.timesSeen.toString(), iso(e.firstSeenMs), iso(e.lastSeenMs),
                ),
            )
        }
        return UTF8_BOM + sb.toString().toByteArray(Charsets.UTF_8)
    }

    internal fun guardFormula(value: String): String =
        if (value.isNotEmpty() && value[0] in FORMULA_STARTS) "'$value" else value

    internal fun quote(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun appendRow(sb: StringBuilder, cells: List<String>) {
        sb.append(cells.joinToString(",") { quote(it) }).append("\r\n")
    }

    private fun iso(ms: Long): String = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))

    private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r')
}
