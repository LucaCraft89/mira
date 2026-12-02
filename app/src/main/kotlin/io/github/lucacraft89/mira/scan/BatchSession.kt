// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode

/** One distinct code collected in batch mode. [count] stays 1 unless "count repeats" is on. */
data class BatchEntry(val code: DockedCode, val count: Int, val firstAtMs: Long) {
    val text: String get() = code.text
}

/** Immutable snapshot the UI renders. */
data class BatchState(
    val entries: List<BatchEntry> = emptyList(),
    val countRepeats: Boolean = false,
    /** The code added or counted last, for the tray's "last scanned" line. */
    val last: BatchEntry? = null,
) {
    val distinct: Int get() = entries.size
    val total: Int get() = entries.sumOf { it.count }
}

/** What one [BatchSession.onVisible] call changed, so the caller can tick, record and so on. */
data class BatchChange(val entry: BatchEntry, val isNew: Boolean)

/**
 * Collects the codes seen while batch mode is on (pure; the caller passes the clock).
 *
 * A code is only taken once it has been in view for [confirmMs] without a gap longer than [gapMs]; a single
 * misread frame, which the tracker keeps on screen for about 300 ms, therefore never lands in the list. A code that
 * stays in view is taken once; after it left for [rearmMs] it can be taken again, which only matters when
 * [countRepeats] is on (otherwise a repeat is ignored).
 */
class BatchSession(
    private val confirmMs: Long = 400,
    private val gapMs: Long = 500,
    private val rearmMs: Long = 1500,
) {
    private class Presence(var since: Long, var lastSeen: Long, var counted: Boolean)

    private val presence = HashMap<String, Presence>()
    private val order = LinkedHashMap<String, BatchEntry>()
    private var countRepeats = false
    private var last: BatchEntry? = null

    val state: BatchState get() = BatchState(order.values.toList(), countRepeats, last)

    fun setCountRepeats(on: Boolean) {
        countRepeats = on
    }

    /**
     * @param codes what is in view right now
     * @param accept asked once per confirmed arrival: false for codes that must never be listed (one-time passwords)
     */
    fun onVisible(codes: List<DockedCode>, nowMs: Long, accept: (DockedCode) -> Boolean = { true }): List<BatchChange> {
        var changes: MutableList<BatchChange>? = null
        for (code in codes) {
            var p = presence[code.text]
            if (p == null || nowMs - p.lastSeen >= rearmMs) {
                p = Presence(since = nowMs, lastSeen = nowMs, counted = false)
                presence[code.text] = p
            } else {
                if (!p.counted && nowMs - p.lastSeen >= gapMs) p.since = nowMs
                p.lastSeen = nowMs
            }
            if (p.counted || nowMs - p.since < confirmMs) continue
            p.counted = true
            if (!accept(code)) continue
            val existing = order[code.text]
            val change = when {
                existing == null -> BatchChange(BatchEntry(code, 1, nowMs), isNew = true)
                countRepeats -> BatchChange(existing.copy(count = existing.count + 1), isNew = false)
                else -> continue
            }
            order[code.text] = change.entry
            last = change.entry
            (changes ?: ArrayList<BatchChange>().also { changes = it }).add(change)
        }
        return changes ?: emptyList()
    }

    fun remove(text: String) {
        order.remove(text)
        if (last?.text == text) last = order.values.lastOrNull()
    }

    fun clear() {
        order.clear()
        presence.clear()
        last = null
    }
}
