// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.ScannabilityResult
import java.util.Locale

/** The QR itself on its background colour. */
@Composable
fun QrPreview(ready: BuildOutcome.Ready, logo: Bitmap?, modifier: Modifier = Modifier) {
    val image = remember(logo) { logo?.asImageBitmap() }
    val desc = stringResource(R.string.create_cd_preview)
    QrView(
        scene = ready.scene,
        style = ready.style,
        logo = image,
        modifier = modifier.semantics { contentDescription = desc },
    )
}

/** Scannability guard result: tick / warning, reasons and contrast ratio. */
@Composable
fun GuardBadge(state: GuardUiState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    when (state) {
        GuardUiState.Idle -> Text(
            stringResource(R.string.create_guard_idle),
            modifier,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        GuardUiState.Checking -> Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.create_guard_checking), style = MaterialTheme.typography.bodyMedium)
        }
        is GuardUiState.Done -> when (val r = state.result) {
            is ScannabilityResult.Ok -> GuardRow(
                modifier, ok = true, title = stringResource(R.string.create_guard_ok),
                lines = listOf(stringResource(R.string.create_guard_contrast, ratioText(r.contrastRatio))),
            )
            is ScannabilityResult.WontScanReliably -> GuardRow(
                modifier, ok = false, title = stringResource(R.string.create_guard_warn),
                lines = r.issues.map { issue ->
                    if (issue == io.github.lucacraft89.mira.core.qrgen.ScanIssue.LOW_CONTRAST) {
                        stringResource(issue.stringRes(), ratioText(r.contrastRatio))
                    } else stringResource(issue.stringRes())
                } + stringResource(R.string.create_guard_contrast, ratioText(r.contrastRatio)),
            )
        }
    }
}

private fun ratioText(r: Double) = String.format(Locale.getDefault(), "%.1f", r)

@Composable
private fun GuardRow(modifier: Modifier, ok: Boolean, title: String, lines: List<String>) {
    val scheme = MaterialTheme.colorScheme
    val container = if (ok) scheme.primaryContainer else scheme.errorContainer
    val onContainer = if (ok) scheme.onPrimaryContainer else scheme.onErrorContainer
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(onContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (ok) "✓" else "⚠", color = container, style = MaterialTheme.typography.labelLarge)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = onContainer)
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = onContainer) }
        }
    }
}

/** Export options: resolution, PNG / SVG save, share. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportSheet(actions: QrExportActions, onDismiss: () -> Unit) {
    val title = stringResource(R.string.create_share_title)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.create_export_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.create_export_resolution), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportResolution.entries.forEach { r ->
                    FilterChip(
                        selected = actions.resolution == r,
                        onClick = { actions.resolution = r },
                        label = { Text(stringResource(R.string.create_px_fmt, r.px)) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { actions.savePng(); onDismiss() }, enabled = !actions.busy) {
                    Text(stringResource(R.string.create_export_png))
                }
                Button(onClick = { actions.saveSvg(); onDismiss() }, enabled = !actions.busy) {
                    Text(stringResource(R.string.create_export_svg))
                }
            }
            if (actions.canShareImage) {
                OutlinedButton(onClick = { actions.shareImage(title); onDismiss() }, enabled = !actions.busy) {
                    Text(stringResource(R.string.create_share_image))
                }
            }
            OutlinedButton(onClick = { actions.shareText(title); onDismiss() }) {
                Text(stringResource(R.string.create_share_text))
            }
            Text(
                stringResource(R.string.create_export_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Shows controller messages as snackbars; a saved file offers a Share action. */
@Composable
fun CreateMessageEffect(controller: CreateController, host: SnackbarHostState, actions: QrExportActions) {
    val resources = LocalResources.current
    val shareTitle = stringResource(R.string.create_share_title)
    LaunchedEffect(controller) {
        controller.messages.collect { m ->
            val withShare = m.savedUri != null && m.savedMime != null
            val result = host.showSnackbar(
                message = resources.getString(m.kind.stringRes()),
                actionLabel = if (withShare) resources.getString(R.string.create_share) else null,
                duration = SnackbarDuration.Short,
            )
            if (withShare && result == SnackbarResult.ActionPerformed) {
                actions.shareSaved(m.savedUri!!, m.savedMime!!, shareTitle)
            }
        }
    }
}

/** Solid scrim colour for text over arbitrary QR backgrounds. */
internal val ScrimColor = Color(0x99000000)
