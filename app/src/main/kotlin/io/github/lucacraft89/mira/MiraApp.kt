package io.github.lucacraft89.mira

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.LaunchedEffect
import io.github.lucacraft89.mira.integration.LaunchRequest
import io.github.lucacraft89.mira.scan.InMemorySettings
import io.github.lucacraft89.mira.scan.ScanScreen
import io.github.lucacraft89.mira.scan.ScanSink
import io.github.lucacraft89.mira.scan.ScanViewModel
import io.github.lucacraft89.mira.ui.theme.MiraTheme

/** Top-level destinations. Each gets a real screen in its milestone. */
sealed interface Route {
    data object Scan : Route
    data object History : Route
    data object Create : Route
    data object Settings : Route

    /** Fullscreen QR for text shared into Mira. */
    data class ShareText(val text: String) : Route

    /** Decode the QR codes in an image shared into Mira ([uri] is an android.net.Uri). */
    data class ShareImage(val uri: Any) : Route
}

@Composable
fun MiraApp(launchRequest: LaunchRequest? = null, onLaunchHandled: () -> Unit = {}) {
    MiraTheme {
        val backStack: SnapshotStateList<Route> = remember { mutableStateListOf(Route.Scan) }
        // Real DataStore-backed settings and the history sink replace these defaults later.
        val settings = remember { InMemorySettings() }
        val scanViewModel: ScanViewModel = viewModel(
            factory = ScanViewModel.Factory(LocalContext.current, settings, ScanSink.NoOp),
        )
        LaunchedEffect(launchRequest) {
            val request = launchRequest ?: return@LaunchedEffect
            // Scan is always the root; deep links push on top of it so Back returns to the scanner.
            while (backStack.size > 1) backStack.removeLastOrNull()
            when (request) {
                LaunchRequest.Scan -> Unit
                LaunchRequest.Create -> backStack.add(Route.Create)
                LaunchRequest.History -> backStack.add(Route.History)
                is LaunchRequest.ShareText -> backStack.add(Route.ShareText(request.text))
                is LaunchRequest.ShareImage -> backStack.add(Route.ShareImage(request.uri))
            }
            onLaunchHandled()
        }
        Surface(modifier = Modifier.fillMaxSize()) {
            NavDisplay(
                backStack = backStack,
                onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
                entryProvider = entryProvider {
                    entry<Route.Scan> {
                        ScanScreen(
                            onOpenHistory = { backStack.add(Route.History) },
                            onOpenCreate = { backStack.add(Route.Create) },
                            onOpenSettings = { backStack.add(Route.Settings) },
                            viewModel = scanViewModel,
                        )
                    }
                    entry<Route.History> { Placeholder(stringResource(R.string.nav_history)) }
                    entry<Route.Create> { Placeholder(stringResource(R.string.nav_create)) }
                    entry<Route.Settings> { Placeholder(stringResource(R.string.nav_settings)) }
                    entry<Route.ShareText> { Placeholder(it.text) }
                    entry<Route.ShareImage> { Placeholder(stringResource(R.string.nav_create)) }
                },
            )
        }
    }
}

@Composable
private fun Placeholder(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text) }
}
