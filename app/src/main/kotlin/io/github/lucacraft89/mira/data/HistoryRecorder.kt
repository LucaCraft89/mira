// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.data

import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.NewHistoryItem
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import io.github.lucacraft89.mira.create.CreateType
import io.github.lucacraft89.mira.create.CreatedSink
import io.github.lucacraft89.mira.scan.ScanSink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Bridges the scanner and the create flow to the encrypted history. The store itself refuses
 * `FIDO:/` and `otpauth:` payloads, so this layer only classifies and forwards.
 */
class HistoryRecorder(
    private val store: HistoryStore,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : ScanSink, CreatedSink {

    override fun onNewScan(code: DockedCode) {
        val parsed = ContentParser.parse(code.text, code.format)
        if (!parsed.shouldPersistToHistory) return
        record(NewHistoryItem(code.text, code.format, parsed.type.name, HistorySource.Scanned, now()))
    }

    override fun onCreated(text: String, formatName: String, type: CreateType) {
        val parsed = ContentParser.parse(text, null)
        record(NewHistoryItem(text, formatName, parsed.type.name, HistorySource.Created, now()))
    }

    private fun record(item: NewHistoryItem) {
        scope.launch { store.record(item) }
    }
}
