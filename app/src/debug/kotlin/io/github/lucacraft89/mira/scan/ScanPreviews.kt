// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import io.github.lucacraft89.mira.core.scanner.CameraUiState
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import io.github.lucacraft89.mira.core.scanner.tracker.OverlayPhase
import io.github.lucacraft89.mira.ui.theme.MiraTheme

private fun previewActions() = ScanActions(
    onOpenHistory = {}, onOpenCreate = {}, onOpenSettings = {}, onViewSize = { _, _ -> }, onPinch = {},
    onTapFocus = { _, _ -> }, onLabelTapped = {}, onTorch = {}, onSwitchCamera = {}, onZoom = {}, onGallery = {},
    onGrantCamera = {}, onOpenAppSettings = {},
    dock = DockCallbacks({}, {}, {}, {}, {}, {}, {}),
)

@Composable
private fun PreviewFor(text: String, format: String = "QRCode") {
    MiraTheme {
        ScanScreenContent(
            state = ScanUiState(
                phase = OverlayPhase.Tracking,
                dock = DockModels.build(DockedCode(text, format)),
                camera = CameraUiState(hasFrontCamera = true, torchAvailable = true, zoomRatio = 2f, maxZoomRatio = 8f, bound = true),
            ),
            permission = CameraPermissionUi.Granted,
            surfaceRequest = null,
            snackbarHostState = remember { SnackbarHostState() },
            actions = previewActions(),
        )
    }
}

@Preview(name = "URL", widthDp = 400, heightDp = 800)
@Composable
private fun UrlPreview() = PreviewFor("http://bit.ly/3xYz")

@Preview(name = "Wi-Fi", widthDp = 400, heightDp = 800)
@Composable
private fun WifiPreview() = PreviewFor("WIFI:T:WPA;S:Cafe;P:secret123;;")

@Preview(name = "Landscape rail", widthDp = 860, heightDp = 400)
@Composable
private fun LandscapePreview() = PreviewFor("https://example.com/path?q=1")

@Preview(name = "Permission", widthDp = 400, heightDp = 800)
@Composable
private fun PermissionPreview() = MiraTheme {
    ScanScreenContent(
        state = ScanUiState(),
        permission = CameraPermissionUi.PermanentlyDenied,
        surfaceRequest = null,
        snackbarHostState = remember { SnackbarHostState() },
        actions = previewActions(),
    )
}
