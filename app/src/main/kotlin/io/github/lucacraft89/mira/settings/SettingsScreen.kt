// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.BuildConfig
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.LockState
import io.github.lucacraft89.mira.data.AppSettings
import io.github.lucacraft89.mira.history.HistoryTransferSection
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    store: HistoryStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val values by settings.values.collectAsState()
    val tuning by settings.tuning.collectAsState()
    val lockEnabled by store.lockEnabled.collectAsState()
    val paused by store.recordingPaused.collectAsState()
    val lockState by store.lockState.collectAsState()
    val unlocked = lockState == LockState.Unlocked
    val needUnlock = stringResource(R.string.settings_unlock_first)
    val failed = stringResource(R.string.settings_change_failed)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_settings)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding: PaddingValues ->
        Column(
            Modifier
                .padding(padding)
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState()),
        ) {
            SectionTitle(stringResource(R.string.settings_section_scanning))
            SwitchRow(
                stringResource(R.string.settings_custom_tab),
                stringResource(R.string.settings_custom_tab_desc),
                values.openLinksInCustomTab,
            ) { settings.setOpenLinksInCustomTab(it) }
            SwitchRow(
                stringResource(R.string.settings_haptics),
                null,
                values.hapticsEnabled,
            ) { settings.setHapticsEnabled(it) }

            HorizontalDivider()
            SectionTitle(stringResource(R.string.settings_section_history))
            SwitchRow(
                stringResource(R.string.settings_history_lock),
                stringResource(R.string.settings_history_lock_desc),
                lockEnabled,
            ) { enabled ->
                if (!unlocked && lockEnabled) {
                    scope.launch { snackbar.showSnackbar(needUnlock) }
                } else {
                    scope.launch { runCatching { store.setLockEnabled(enabled) }.onFailure { snackbar.showSnackbar(failed) } }
                }
            }
            SwitchRow(
                stringResource(R.string.settings_history_pause),
                stringResource(R.string.settings_history_pause_desc),
                paused,
            ) { scope.launch { store.setRecordingPaused(it) } }
            if (unlocked) {
                HistoryTransferSection(store = store, onMessage = { scope.launch { snackbar.showSnackbar(it) } })
            } else {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_backup_locked)) },
                    supportingContent = { Text(stringResource(R.string.settings_backup_locked_desc)) },
                )
            }

            HorizontalDivider()
            SectionTitle(stringResource(R.string.settings_section_general))
            if (Build.VERSION.SDK_INT >= 33) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_language)) },
                    supportingContent = { Text(stringResource(R.string.settings_language_desc)) },
                    trailingContent = {
                        TextButton(onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }) { Text(stringResource(R.string.settings_language_open)) }
                    },
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_about)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_about_body, BuildConfig.VERSION_NAME))
                },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_licenses)) },
                supportingContent = { Text(stringResource(R.string.settings_licenses_body)) },
            )

            HorizontalDivider()
            SectionTitle(stringResource(R.string.settings_section_developer))
            SwitchRow(
                stringResource(R.string.settings_debug_overlay),
                stringResource(R.string.settings_debug_overlay_desc),
                tuning.debugEnabled,
            ) { settings.setTuning(tuning.copy(debugEnabled = it)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun SwitchRow(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = description?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
    )
}
