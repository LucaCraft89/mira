// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira

import android.net.Uri
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import io.github.lucacraft89.mira.create.CreateScreen
import io.github.lucacraft89.mira.create.FileProviderShareUriProvider
import io.github.lucacraft89.mira.create.ShareInQrScreen
import io.github.lucacraft89.mira.history.HistoryScreen
import io.github.lucacraft89.mira.integration.LaunchRequest
import io.github.lucacraft89.mira.scan.BatchScreen
import io.github.lucacraft89.mira.scan.ScanScreen
import io.github.lucacraft89.mira.scan.ScanViewModel
import io.github.lucacraft89.mira.settings.SettingsScreen
import io.github.lucacraft89.mira.ui.theme.MiraTheme

/** Top-level destinations. Scan is always the root. */
sealed interface Route {
    data object Scan : Route
    data object History : Route
    data object Create : Route
    data object Settings : Route

    /** The list collected in batch mode. */
    data object Batch : Route

    /** Fullscreen QR for text shared into Mira. */
    data class ShareText(val text: String) : Route

    /** Fullscreen QR (with Save PNG / Share / Edit style) for an existing history entry. */
    data class ShowQr(val text: String) : Route
}

/** Offers the previous run's crash report (if any) for copying. */
@Composable
private fun CrashReportDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashReporter.read(context)) }
    val text = report ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { CrashReporter.clear(context); report = null },
        title = { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.crash_title)) },
        text = {
            androidx.compose.foundation.layout.Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            ) {
                androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.crash_body))
                androidx.compose.material3.Text(
                    text.take(1500),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Mira crash report", text))
                CrashReporter.clear(context)
                report = null
            }) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.crash_copy)) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { CrashReporter.clear(context); report = null }) {
                androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(R.string.crash_dismiss))
            }
        },
    )
}

@Composable
fun MiraApp(launchRequest: LaunchRequest? = null, onLaunchHandled: () -> Unit = {}) {
    MiraTheme {
        val context = LocalContext.current
        val container = remember { (context.applicationContext as MiraApplication).container }
        val shareUris = remember { FileProviderShareUriProvider(context, "${context.packageName}.qrshare") }
        val backStack: SnapshotStateList<Route> = remember { mutableStateListOf(Route.Scan) }
        val scanViewModel: ScanViewModel = viewModel(
            factory = ScanViewModel.Factory(context, container.settings, container.recorder),
        )
        val pop: () -> Unit = { if (backStack.size > 1) backStack.removeLastOrNull() }
        CrashReportDialog()

        LaunchedEffect(launchRequest) {
            val request = launchRequest ?: return@LaunchedEffect
            // Deep links push on top of Scan so Back returns to the scanner.
            while (backStack.size > 1) backStack.removeLastOrNull()
            when (request) {
                LaunchRequest.Scan -> Unit
                LaunchRequest.Create -> backStack.add(Route.Create)
                LaunchRequest.History -> backStack.add(Route.History)
                is LaunchRequest.ShareText -> backStack.add(Route.ShareText(request.text))
                // A shared image is decoded and shown in the scanner's dock.
                is LaunchRequest.ShareImage -> scanViewModel.onImagePicked(request.uri as? Uri)
            }
            onLaunchHandled()
        }

        Surface(modifier = Modifier.fillMaxSize()) {
            NavDisplay(
                backStack = backStack,
                onBack = pop,
                entryProvider = entryProvider {
                    entry<Route.Scan> {
                        ScanScreen(
                            onOpenHistory = { backStack.add(Route.History) },
                            onOpenCreate = { backStack.add(Route.Create) },
                            onOpenSettings = { backStack.add(Route.Settings) },
                            onOpenBatch = { backStack.add(Route.Batch) },
                            viewModel = scanViewModel,
                        )
                    }
                    entry<Route.History> {
                        HistoryScreen(
                            store = container.historyStore,
                            onBack = pop,
                            onShowAsQr = { backStack.add(Route.ShowQr(it)) },
                            settings = container.settings,
                        )
                    }
                    entry<Route.Create> {
                        CreateScreen(onBack = pop, sink = container.recorder, shareUris = shareUris)
                    }
                    entry<Route.Batch> {
                        BatchScreen(viewModel = scanViewModel, onBack = pop)
                    }
                    entry<Route.Settings> {
                        SettingsScreen(settings = container.settings, store = container.historyStore, onBack = pop)
                    }
                    entry<Route.ShareText> {
                        ShareInQrScreen(text = it.text, onClose = pop, sink = container.recorder, shareUris = shareUris)
                    }
                    entry<Route.ShowQr> {
                        // Same screen as shared-in text; the entry is already in history, so the
                        // first button exports a PNG instead of saving to history.
                        ShareInQrScreen(text = it.text, onClose = pop, shareUris = shareUris, saveAsPng = true)
                    }
                },
            )
        }
    }
}
