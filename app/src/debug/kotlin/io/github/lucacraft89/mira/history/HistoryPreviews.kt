// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.lucacraft89.mira.ui.theme.MiraTheme
import java.time.ZoneId

@Preview(name = "Rows", widthDp = 400)
@Composable
private fun RowsPreview() {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    MiraTheme {
        Surface {
            Column {
                FakeHistoryStore.sampleEntries(now).forEach { entry ->
                    HistoryRow(HistoryRows.build(entry, zone), now, zone, onOpen = {}, onTogglePin = {})
                }
            }
        }
    }
}

@Preview(name = "Locked", widthDp = 400, heightDp = 700)
@Composable
private fun LockedPreview() = MiraTheme { Surface { HistoryLockScreen(error = null, onUnlock = {}) } }

@Preview(name = "Locked, failed", widthDp = 400, heightDp = 700)
@Composable
private fun LockedFailedPreview() = MiraTheme { Surface { HistoryLockScreen(error = UnlockError.FAILED, onUnlock = {}) } }

@Preview(name = "Export password", widthDp = 400, heightDp = 700)
@Composable
private fun ExportPasswordPreview() = MiraTheme { ExportPasswordDialog(onConfirm = { _, _ -> null }, onDismiss = {}) }

@Preview(name = "Plain export warning", widthDp = 400, heightDp = 700)
@Composable
private fun PlainWarningPreview() = MiraTheme { PlainExportWarningDialog(onConfirm = {}, onDismiss = {}) }
