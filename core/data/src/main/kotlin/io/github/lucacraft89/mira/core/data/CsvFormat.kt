// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data

/**
 * Spreadsheet-friendly CSV: RFC 4180 quoting, CRLF line ends, UTF-8 with a byte-order mark (so Excel does not read
 * accents as mojibake).
 *
 * Values are attacker-controlled (they come from scanned codes), so a cell that a spreadsheet would run as a formula
 * (starting with `=`, `+`, `-`, `@`, tab or carriage return) gets a leading apostrophe, as OWASP recommends.
 */
object CsvFormat {
    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r')

    fun encode(header: List<String>, rows: List<List<String>>): ByteArray {
        val sb = StringBuilder()
        append(sb, header)
        for (r in rows) append(sb, r.map(::guardFormula))
        return UTF8_BOM + sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun guardFormula(value: String): String =
        if (value.isNotEmpty() && value[0] in FORMULA_STARTS) "'$value" else value

    fun quote(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun append(sb: StringBuilder, cells: List<String>) {
        sb.append(cells.joinToString(",") { quote(it) }).append("\r\n")
    }
}
