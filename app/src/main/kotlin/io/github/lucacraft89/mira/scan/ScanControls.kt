// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.scanner.CameraUiState

/** Floating toolbar at the top: [History | Create | Settings]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ScanToolbar(
    onOpenHistory: () -> Unit,
    onOpenCreate: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HorizontalFloatingToolbar(expanded = true, modifier = modifier) {
        TextButton(onClick = onOpenHistory) {
            Icon(ScanIcons.History, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.nav_history))
        }
        TextButton(onClick = onOpenCreate) {
            Icon(ScanIcons.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.nav_create))
        }
        IconButton(onClick = onOpenSettings) {
            Icon(ScanIcons.Settings, contentDescription = stringResource(R.string.nav_settings))
        }
    }
}

/** Flash, camera switch and gallery buttons. [vertical] for the landscape layout. */
@Composable
fun ScanControlButtons(
    camera: CameraUiState,
    onTorch: (Boolean) -> Unit,
    onSwitchCamera: () -> Unit,
    onGallery: () -> Unit,
    vertical: Boolean,
    modifier: Modifier = Modifier,
) {
    val content: @Composable () -> Unit = {
        FilledTonalIconToggleButton(
            checked = camera.torchOn,
            onCheckedChange = onTorch,
            enabled = camera.torchAvailable,
        ) {
            Icon(
                if (camera.torchOn) ScanIcons.FlashOn else ScanIcons.FlashOff,
                contentDescription = stringResource(if (camera.torchOn) R.string.cd_flash_off else R.string.cd_flash_on),
            )
        }
        if (camera.hasFrontCamera) {
            FilledTonalIconButton(onClick = onSwitchCamera) {
                Icon(ScanIcons.SwitchCamera, contentDescription = stringResource(R.string.cd_switch_camera))
            }
        }
        FilledTonalIconButton(onClick = onGallery) {
            Icon(ScanIcons.Gallery, contentDescription = stringResource(R.string.cd_gallery))
        }
    }
    if (vertical) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** Zoom slider bound to the camera's zoom ratios. Hidden when the camera cannot zoom. */
@Composable
fun ZoomSlider(camera: CameraUiState, onZoom: (Float) -> Unit, modifier: Modifier = Modifier) {
    if (!camera.bound || camera.maxZoomRatio <= camera.minZoomRatio + 0.01f) return
    val cd = stringResource(R.string.cd_zoom)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = camera.zoomRatio.coerceIn(camera.minZoomRatio, camera.maxZoomRatio),
                onValueChange = onZoom,
                valueRange = camera.minZoomRatio..camera.maxZoomRatio,
                modifier = Modifier.weight(1f).semantics { contentDescription = cd },
            )
            Text(
                formatZoom(camera.zoomRatio),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.End,
                modifier = Modifier.width(48.dp),
            )
        }
    }
}

/** Shown instead of the viewfinder while the camera permission is missing. */
@Composable
fun CameraPermissionPrompt(
    state: CameraPermissionUi,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(
            Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.perm_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                stringResource(
                    if (state == CameraPermissionUi.PermanentlyDenied) R.string.perm_denied_forever else R.string.perm_rationale,
                ),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state == CameraPermissionUi.PermanentlyDenied) {
                Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.perm_open_settings))
                }
            } else {
                Button(onClick = onGrant, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.perm_grant))
                }
            }
        }
    }
}
