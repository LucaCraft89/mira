// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.NewHistoryItem

/** What may never be stored, whatever the caller does (SPEC §4 "Never saved"). */
internal object RecordPolicy {
    private val rejectedPrefixes = listOf("fido:/", "otpauth:", "otpauth-migration:")
    private val rejectedTypes = setOf("OTP", "PASSKEY")

    fun isRejected(text: String, type: String = ""): Boolean {
        if (type.uppercase() in rejectedTypes) return true
        val t = text.trimStart()
        return rejectedPrefixes.any { t.startsWith(it, ignoreCase = true) }
    }

    fun isRejected(item: NewHistoryItem) = isRejected(item.text, item.type)
}

/** The three FTS columns for one entry. */
internal data class FtsFields(val text: String, val title: String, val notes: String)

/**
 * Decides what goes into the full-text index. Sensitive payloads (Wi-Fi: the raw text embeds the
 * password) are never indexed verbatim; only the SSID (plus the user's own title/notes) is.
 */
internal object FtsPolicy {
    private val sensitiveTypes = setOf("WIFI")

    fun isSensitive(type: String, text: String): Boolean =
        type.uppercase() in sensitiveTypes || text.trimStart().startsWith("WIFI:", ignoreCase = true)

    fun indexedFields(type: String, text: String, title: String?, notes: String?): FtsFields {
        val indexedText = if (isSensitive(type, text)) wifiSsid(text).orEmpty() else text
        return FtsFields(indexedText, title.orEmpty(), notes.orEmpty())
    }

    /** SSID of a `WIFI:T:WPA;S:name;P:pw;;` payload, honouring backslash escapes; null if absent. */
    fun wifiSsid(payload: String): String? {
        val t = payload.trimStart()
        if (!t.startsWith("WIFI:", ignoreCase = true)) return null
        val body = t.substring(5)
        var i = 0
        var key: String? = null
        var field = StringBuilder()
        // Tiny state machine: split on unescaped ';', key is the part before the first unescaped ':'.
        var keyDone = false
        fun flush(): String? {
            val k = key
            val v = field.toString()
            key = null; field = StringBuilder(); keyDone = false
            return if (k.equals("S", ignoreCase = true)) v else null
        }
        while (i < body.length) {
            val c = body[i]
            when {
                c == '\\' && i + 1 < body.length -> { field.append(body[i + 1]); i++ }
                c == ':' && !keyDone -> { key = field.toString(); field = StringBuilder(); keyDone = true }
                c == ';' -> flush()?.let { return it }
                else -> field.append(c)
            }
            i++
        }
        return flush()
    }
}

/** Turns free user input into a safe FTS4 MATCH expression: AND of prefix terms. */
internal object FtsQuery {
    /** Null when the input has no searchable token (caller then lists everything). */
    fun build(input: String): String? {
        val tokens = input.split(Regex("\\s+"))
            .map { tok -> tok.filter { it.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { "\"$it\"*" }
    }
}

/** Dedup and import merge rules. Pure so they can be unit tested without a database. */
internal object HistoryMerge {
    /** The same text scanned again: bump the timestamp and the counter. */
    fun bumpOnScan(existing: HistoryEntry, atMs: Long): HistoryEntry = existing.copy(
        lastSeenMs = maxOf(existing.lastSeenMs, atMs),
        firstSeenMs = minOf(existing.firstSeenMs, atMs),
        timesSeen = existing.timesSeen + 1,
    )

    /**
     * Merge an imported duplicate into the stored entry: newer lastSeen wins, firstSeen is the earliest,
     * pinned is OR-ed, title/notes keep whichever is present (the newer entry's value first).
     */
    fun mergeImported(existing: HistoryEntry, imported: HistoryEntry): HistoryEntry {
        val importedNewer = imported.lastSeenMs > existing.lastSeenMs
        val (newer, older) = if (importedNewer) imported to existing else existing to imported
        return existing.copy(
            format = newer.format,
            type = newer.type,
            lastSeenMs = maxOf(existing.lastSeenMs, imported.lastSeenMs),
            firstSeenMs = minOf(existing.firstSeenMs, imported.firstSeenMs),
            timesSeen = maxOf(existing.timesSeen, imported.timesSeen),
            pinned = existing.pinned || imported.pinned,
            title = newer.title?.takeIf { it.isNotBlank() } ?: older.title,
            notes = newer.notes?.takeIf { it.isNotBlank() } ?: older.notes,
        )
    }
}
