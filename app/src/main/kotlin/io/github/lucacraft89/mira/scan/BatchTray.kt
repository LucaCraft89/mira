// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.parser.JvmSpoofDetector

/** Single | Batch switch shown under the toolbar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanModeSwitch(batch: Boolean, onBatch: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier) {
        SegmentedButton(
            selected = !batch,
            onClick = { onBatch(false) },
            shape = SegmentedButtonDefaults.itemShape(0, 2),
            label = { Text(stringResource(R.string.batch_mode_single)) },
        )
        SegmentedButton(
            selected = batch,
            onClick = { onBatch(true) },
            shape = SegmentedButtonDefaults.itemShape(1, 2),
            label = { Text(stringResource(R.string.batch_mode_batch)) },
        )
    }
}

/** Replaces the dock while batch mode is on: how many codes so far, the last one, and the way to the list. */
@Composable
fun BatchTray(
    state: BatchState,
    onReview: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // One polite live region, so TalkBack reads each new code without the user hunting for it.
            Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                if (state.entries.isEmpty()) {
                    Text(stringResource(R.string.batch_tray_empty), style = MaterialTheme.typography.bodyLarge)
                } else {
                    Text(
                        pluralStringResource(R.plurals.batch_codes, state.distinct, state.distinct) +
                            if (state.countRepeats && state.total != state.distinct) {
                                " · " + pluralStringResource(R.plurals.batch_scans, state.total, state.total)
                            } else "",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    state.last?.let { last ->
                        val title = remember(last.code) { DockModels.build(last.code, JvmSpoofDetector).title }
                        Text(
                            stringResource(R.string.batch_last, title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onReview, enabled = state.entries.isNotEmpty(), modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.batch_review))
                }
                TextButton(onClick = onExit) { Text(stringResource(R.string.batch_exit)) }
            }
        }
    }
}
