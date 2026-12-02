// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class BatchExportTest {
    private fun e(text: String, format: String = "QR_CODE", count: Int = 1, at: Long = 0) = BatchEntry(DockedCode(text, format), count, at)

    @Test fun csvHasBomHeaderTypesAndCounts() {
        val bytes = BatchExport.csv(listOf(e("https://example.com", count = 2, at = 86_400_000L), e("4006381333931", "EAN_13")))
        assertEquals(listOf(0xEF, 0xBB, 0xBF), bytes.take(3).map { it.toInt() and 0xFF })
        assertEquals(
            "content,type,format,count,first_scanned_utc\r\n" +
                "https://example.com,URL,QR_CODE,2,1970-01-02T00:00:00Z\r\n" +
                "4006381333931,BARCODE,EAN_13,1,1970-01-01T00:00:00Z\r\n",
            String(bytes, 3, bytes.size - 3, Charsets.UTF_8),
        )
    }

    @Test fun csvNeutralisesFormulasAndQuotesMultiline() {
        val csv = String(BatchExport.csv(listOf(e("=2+2"), e("a,\"b\"\nc"))), Charsets.UTF_8)
        assertEquals(true, csv.contains("\r\n'=2+2,"))
        assertEquals(true, csv.contains("\"a,\"\"b\"\"\nc\","))
    }

    @Test fun textIsOneCodePerLine() {
        assertEquals("A\nB C\nD", BatchExport.text(listOf(e("A"), e("B\r\nC"), e("D"))))
        assertEquals("", BatchExport.text(emptyList()))
    }

    @Test fun fileName() {
        assertEquals("mira-batch-2026-12-02.csv", BatchExport.fileName(LocalDate.of(2026, 12, 2)))
    }
}
