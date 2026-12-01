// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import java.io.ByteArrayOutputStream

/** One content line of a vCard / iCalendar object. */
internal class ContentLine(val name: String, val params: Map<String, List<String>>, val value: String) {
    fun param(name: String): String? = params[name]?.firstOrNull()
}

/** Shared vCard / iCalendar line handling. */
internal object ContentLines {
    private val LINE_BREAK = Regex("\r\n|\n|\r")

    private fun isQpOpen(sb: CharSequence): Boolean {
        if (sb.isEmpty() || sb[sb.length - 1] != '=') return false
        val s = sb.toString()
        return s.substringBefore(':').uppercase().contains("QUOTED-PRINTABLE")
    }

    /** Splits into logical lines: unfolds RFC 5545/6350 folding and vCard 2.1 quoted-printable soft breaks. */
    fun unfold(text: String): List<String> {
        val out = ArrayList<StringBuilder>()
        var qpOpen = false
        for (line in text.split(LINE_BREAK)) {
            if (qpOpen && out.isNotEmpty()) {
                val sb = out.last()
                sb.setLength(sb.length - 1) // drop soft-break '='
                sb.append(line)
                qpOpen = isQpOpen(sb)
            } else if (out.isNotEmpty() && line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t')) {
                val sb = out.last()
                sb.append(line, 1, line.length)
                qpOpen = isQpOpen(sb)
            } else {
                val sb = StringBuilder(line)
                out.add(sb)
                qpOpen = isQpOpen(sb)
            }
        }
        return out.map { it.toString() }
    }

    fun parse(line: String): ContentLine? {
        var inQuotes = false
        var colon = -1
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') inQuotes = !inQuotes
            else if (c == ':' && !inQuotes) { colon = i; break }
        }
        if (colon <= 0) return null
        val head = line.substring(0, colon)
        var value = line.substring(colon + 1)
        val parts = splitOutsideQuotes(head, ';')
        val name = parts[0].trim().substringAfterLast('.').uppercase()
        if (name.isEmpty()) return null
        val params = LinkedHashMap<String, List<String>>()
        for (p in parts.drop(1)) {
            val eq = p.indexOf('=')
            if (eq < 0) {
                val bare = p.trim().uppercase()
                if (bare.isEmpty()) continue
                val key = if (bare in ENCODINGS) "ENCODING" else "TYPE"
                params[key] = (params[key] ?: emptyList()) + bare
            } else {
                val key = p.substring(0, eq).trim().uppercase()
                val vals = splitOutsideQuotes(p.substring(eq + 1), ',').map { it.trim().removeSurrounding("\"") }
                params[key] = (params[key] ?: emptyList()) + vals
            }
        }
        val enc = params["ENCODING"]?.joinToString(",")?.uppercase() ?: ""
        if (enc.contains("QUOTED-PRINTABLE")) {
            value = qpDecode(value, params["CHARSET"]?.firstOrNull())
        }
        return ContentLine(name, params, value)
    }

    private val ENCODINGS = setOf("QUOTED-PRINTABLE", "BASE64", "7BIT", "8BIT", "B", "Q")

    private fun splitOutsideQuotes(s: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var q = false
        for (c in s) {
            if (c == '"') { q = !q; cur.append(c) }
            else if (c == sep && !q) { out.add(cur.toString()); cur.setLength(0) }
            else cur.append(c)
        }
        out.add(cur.toString())
        return out
    }

    fun qpDecode(s: String, charset: String?): String {
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '=' && i + 2 < s.length && hex(s[i + 1]) >= 0 && hex(s[i + 2]) >= 0) {
                out.write(hex(s[i + 1]) * 16 + hex(s[i + 2]))
                i += 3
            } else {
                out.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return String(out.toByteArray(), resolveCharset(charset))
    }

    /** vCard/iCal TEXT unescaping: \n \N -> newline, \\ \; \, \: -> the character. */
    fun unescapeText(s: String): String {
        if (s.indexOf('\\') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                sb.append(if (n == 'n' || n == 'N') '\n' else n)
                i += 2
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    /** Splits a structured value (N, ADR, ORG) on unescaped `;` and unescapes each component. */
    fun splitStructured(s: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) { cur.append(c).append(s[i + 1]); i += 2; continue }
            if (c == ';') { out.add(unescapeText(cur.toString())); cur.setLength(0) } else cur.append(c)
            i++
        }
        out.add(unescapeText(cur.toString()))
        return out
    }
}
