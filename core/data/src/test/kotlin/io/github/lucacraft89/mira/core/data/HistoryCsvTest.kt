// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCsvTest {
    private fun entry(
        text: String, title: String? = null, notes: String? = null, pinned: Boolean = false,
        source: HistorySource = HistorySource.Scanned,
    ) = HistoryEntry(
        id = 1, text = text, format = "QR_CODE", type = "URL", source = source, title = title, notes = notes,
        pinned = pinned, firstSeenMs = 0, lastSeenMs = 86_400_000L, timesSeen = 3,
    )

    private fun decode(bytes: ByteArray): String {
        assertEquals("UTF-8 BOM first", listOf(0xEF, 0xBB, 0xBF), bytes.take(3).map { it.toInt() and 0xFF })
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }

    @Test fun headerAndOneRow() {
        val csv = decode(HistoryCsv.encode(listOf(entry("https://example.com", title = "Site", pinned = true))))
        assertEquals(
            "content,type,format,source,title,notes,pinned,times_seen,first_seen_utc,last_seen_utc\r\n" +
                "https://example.com,URL,QR_CODE,scanned,Site,,true,3,1970-01-01T00:00:00Z,1970-01-02T00:00:00Z\r\n",
            csv,
        )
    }

    @Test fun emptyHistoryIsJustTheHeader() {
        assertEquals(HistoryCsv.HEADER.joinToString(",") + "\r\n", decode(HistoryCsv.encode(emptyList())))
    }

    @Test fun quotesCommasQuotesAndNewlines() {
        assertEquals("plain", HistoryCsv.quote("plain"))
        assertEquals("\"a,b\"", HistoryCsv.quote("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", HistoryCsv.quote("say \"hi\""))
        assertEquals("\"line1\nline2\"", HistoryCsv.quote("line1\nline2"))
        assertEquals("\"a\r\nb\"", HistoryCsv.quote("a\r\nb"))
    }

    @Test fun formulaStartsAreNeutralised() {
        for (start in listOf("=1+1", "+1", "-1", "@SUM(A1)", "\tx", "\rx")) {
            assertEquals("'$start", HistoryCsv.guardFormula(start))
        }
        assertEquals("safe=value", HistoryCsv.guardFormula("safe=value"))
        assertEquals("", HistoryCsv.guardFormula(""))
        val csv = decode(HistoryCsv.encode(listOf(entry("=HYPERLINK(\"http://evil\",\"x\")", title = "-2+3", notes = "@x"))))
        val row = csv.lines()[1]
        assertTrue(row, row.startsWith("\"'=HYPERLINK(\"\"http://evil\"\",\"\"x\"\")\","))
        assertTrue(row, row.contains(",'-2+3,'@x,"))
    }

    @Test fun unicodeSurvives() {
        val csv = decode(HistoryCsv.encode(listOf(entry("Caffè ☕ 日本語"))))
        assertTrue(csv.contains("Caffè ☕ 日本語"))
    }
}
