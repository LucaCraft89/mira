// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

internal fun percentDecode(s: String, plusAsSpace: Boolean = false): String {
    if (s.indexOf('%') < 0 && !(plusAsSpace && s.indexOf('+') >= 0)) return s
    val out = ByteArrayOutputStream(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '%' && i + 2 < s.length && hex(s[i + 1]) >= 0 && hex(s[i + 2]) >= 0) {
            out.write(hex(s[i + 1]) * 16 + hex(s[i + 2]))
            i += 3
        } else {
            if (c == '+' && plusAsSpace) out.write(' '.code) else out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

internal fun hex(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

/** Splits `a=b&c=d`; keys lower-cased, values percent-decoded. */
internal fun parseQuery(q: String, plusAsSpace: Boolean): List<Pair<String, String>> =
    q.split('&').filter { it.isNotEmpty() }.map {
        val eq = it.indexOf('=')
        val k = if (eq < 0) it else it.substring(0, eq)
        val v = if (eq < 0) "" else it.substring(eq + 1)
        percentDecode(k, plusAsSpace).lowercase() to percentDecode(v, plusAsSpace)
    }

internal fun List<Pair<String, String>>.firstValue(key: String): String? = firstOrNull { it.first == key }?.second
internal fun List<Pair<String, String>>.allValues(key: String): List<String> = filter { it.first == key }.map { it.second }

/**
 * Tokenizer for `KEY:value;KEY:value;;` payloads (WIFI:, MECARD:, MATMSG:). Backslash escapes any
 * character; a value starting with `"` is read up to the closing quote. Truncated input yields
 * the fields seen so far. Keys are upper-cased.
 */
internal fun splitFields(body: String): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    var i = 0
    val n = body.length
    while (i < n) {
        val key = StringBuilder()
        var foundColon = false
        while (i < n) {
            val c = body[i]
            if (c == ':') { foundColon = true; i++; break }
            if (c == ';') { i++; break }
            key.append(c); i++
        }
        if (!foundColon) continue
        val value = StringBuilder()
        if (i < n && body[i] == '"') {
            i++
            while (i < n && body[i] != '"') {
                if (body[i] == '\\' && i + 1 < n) i++
                value.append(body[i]); i++
            }
            if (i < n) i++ // closing quote
            while (i < n && body[i] != ';') i++ // ignore junk after the quote
            if (i < n) i++
        } else {
            while (i < n && body[i] != ';') {
                if (body[i] == '\\' && i + 1 < n) i++
                value.append(body[i]); i++
            }
            if (i < n) i++
        }
        out.add(key.toString().trim().uppercase() to value.toString())
    }
    return out
}

internal fun String.nullIfBlank(): String? = trim().ifEmpty { null }

internal fun resolveCharset(name: String?): Charset =
    if (name == null) Charsets.UTF_8 else runCatching { Charset.forName(name.trim()) }.getOrDefault(Charsets.UTF_8)
