// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.LockState
import io.github.lucacraft89.mira.core.parser.Barcode
import io.github.lucacraft89.mira.core.parser.Otp
import io.github.lucacraft89.mira.core.parser.Passkey
import io.github.lucacraft89.mira.core.parser.Wifi
import io.github.lucacraft89.mira.scan.ActionLauncher
import io.github.lucacraft89.mira.scan.DockAction
import io.github.lucacraft89.mira.scan.DockField
import io.github.lucacraft89.mira.scan.DockUiModel
import io.github.lucacraft89.mira.scan.FieldKind
import io.github.lucacraft89.mira.scan.InMemorySettings
import io.github.lucacraft89.mira.scan.ScanIcons
import io.github.lucacraft89.mira.scan.SettingsReader
import io.github.lucacraft89.mira.scan.stringRes
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.Locale

/**
 * Detail of one saved code: full content, type, dates, rename, notes, pin, delete, the same actions as the scanner
 * dock and "Show as QR".
 *
 * @param entryId id from [HistoryListScreen]'s `onOpenEntry`
 * @param onBack leave the detail (also called when the entry was deleted here, or the history got locked)
 * @param onShowAsQr receives the code's original text
 * @param settings Custom Tab preference for the "Open" action
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryDetailScreen(
    store: HistoryStore,
    entryId: Long,
    onBack: () -> Unit,
    onShowAsQr: (String) -> Unit,
    modifier: Modifier = Modifier,
    settings: SettingsReader = remember { InMemorySettings() },
    viewModel: HistoryDetailViewModel = viewModel(
        key = "history-detail-$entryId",
        factory = HistoryDetailViewModel.Factory(store, entryId),
    ),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lockState by store.lockState.collectAsStateWithLifecycle()
    val lockEnabled by store.lockEnabled.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    var showDelete by rememberSaveable { mutableStateOf(false) }
    var showRename by rememberSaveable { mutableStateOf(false) }

    // The key is gone from memory once locked: go back to the list, which shows the lock screen.
    LaunchedEffect(lockState, lockEnabled) {
        if (lockState == LockState.Locked && lockEnabled) onBack()
    }

    val launcher = remember(context, settings, resources) {
        ActionLauncher(context, settings) { message ->
            scope.launch { snackbar.showSnackbar(resources.getString(message.stringRes())) }
        }
    }
    val loaded = state as? HistoryDetailState.Loaded
    val noteSaved = stringResource(R.string.history_detail_notes_saved)

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(HistoryIcons.ArrowBack, contentDescription = stringResource(R.string.history_cd_back))
                    }
                },
                actions = {
                    if (loaded != null) {
                        val pinned = loaded.entry.pinned
                        IconButton(onClick = { viewModel.setPinned(!pinned) }) {
                            Icon(
                                if (pinned) HistoryIcons.Star else HistoryIcons.StarBorder,
                                contentDescription = stringResource(if (pinned) R.string.history_cd_unpin else R.string.history_cd_pin),
                                tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { showDelete = true }) {
                            Icon(HistoryIcons.Delete, contentDescription = stringResource(R.string.history_detail_delete))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (val s = state) {
            HistoryDetailState.Loading -> Unit
            HistoryDetailState.NotFound -> Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.history_detail_not_found), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.size(16.dp))
                TextButton(onClick = onBack) { Text(stringResource(R.string.history_cd_back)) }
            }
            is HistoryDetailState.Loaded -> DetailContent(
                loaded = s,
                launcher = launcher,
                onRename = { showRename = true },
                onSaveNotes = {
                    viewModel.saveNotes(it)
                    scope.launch { snackbar.showSnackbar(noteSaved) }
                },
                onShowAsQr = { onShowAsQr(s.entry.text) },
                modifier = Modifier.padding(padding),
            )
        }
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.history_delete_title)) },
            text = { Text(stringResource(R.string.history_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showDelete = false
                    viewModel.delete(onDone = onBack)
                }) { Text(stringResource(R.string.history_detail_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text(stringResource(R.string.history_cancel)) } },
        )
    }
    if (showRename && loaded != null) {
        RenameDialog(
            initial = loaded.entry.title.orEmpty(),
            onDismiss = { showRename = false },
            onSave = {
                showRename = false
                viewModel.rename(it)
            },
        )
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_rename_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(120) },
                singleLine = true,
                label = { Text(stringResource(R.string.history_rename_hint)) },
                supportingText = { Text(stringResource(R.string.history_rename_supporting)) },
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.history_rename_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(
    loaded: HistoryDetailState.Loaded,
    launcher: ActionLauncher,
    onRename: () -> Unit,
    onSaveNotes: (String) -> Unit,
    onShowAsQr: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = loaded.entry
    val dock = loaded.dock
    val locale = LocalConfiguration.current.locales[0]
    val zone = remember { ZoneId.systemDefault() }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Header: icon, type, name, rename
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                Icon(
                    ScanIcons.forType(dock.typeLabel),
                    contentDescription = null,
                    modifier = Modifier.padding(12.dp).size(28.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(dock.typeLabel.stringRes()),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (entry.source == HistorySource.Created) {
                        Spacer(Modifier.width(8.dp))
                        CreatedTag()
                    }
                }
                Text(loaded.displayTitle, style = MaterialTheme.typography.headlineSmall)
            }
            IconButton(onClick = onRename) {
                Icon(HistoryIcons.Edit, contentDescription = stringResource(R.string.history_detail_rename))
            }
        }

        // Warnings and notices
        if (dock.warnings.isNotEmpty() || dock.notices.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                dock.warnings.forEach { Callout(stringResource(it.stringRes()), severe = true) }
                dock.notices.forEach { Callout(stringResource(it.stringRes()), severe = it != io.github.lucacraft89.mira.scan.DockNotice.OTP_NEVER_SAVED) }
            }
        }

        // Content
        SectionCard(title = stringResource(R.string.history_detail_content)) {
            ContentBody(dock)
        }

        // Actions (same as the scanner dock)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (dock.primary != DockAction.COPY) {
                Button(onClick = { launcher.perform(dock) }, enabled = dock.primaryEnabled) {
                    Text(stringResource(dock.primary.stringRes()))
                }
            }
            if (dock.canCopy) {
                val label = if (dock.content is Wifi) R.string.action_copy_password else R.string.action_copy
                FilledTonalButton(onClick = { launcher.copy(dock.copyText, dock.sensitive) }) { Text(stringResource(label)) }
            }
            if (dock.canShare) {
                OutlinedButton(onClick = { launcher.share(dock.shareText) }) { Text(stringResource(R.string.cd_share)) }
            }
            OutlinedButton(onClick = onShowAsQr) {
                Icon(HistoryIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.history_detail_show_qr))
            }
        }

        // Details
        SectionCard(title = stringResource(R.string.history_detail_details)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LabeledValue(
                    stringResource(R.string.history_detail_source),
                    stringResource(if (entry.source == HistorySource.Created) R.string.history_source_created else R.string.history_source_scanned),
                )
                LabeledValue(stringResource(R.string.history_detail_first_seen), HistoryGrouping.formatDateTime(entry.firstSeenMs, zone, locale))
                LabeledValue(stringResource(R.string.history_detail_last_seen), HistoryGrouping.formatDateTime(entry.lastSeenMs, zone, locale))
                LabeledValue(stringResource(R.string.history_detail_times_seen), entry.timesSeen.toString())
            }
        }

        NotesSection(entry = entry, onSave = onSaveNotes)
        Spacer(Modifier.size(16.dp))
    }
}

/** Full content. Wi-Fi never shows the raw payload (it contains the password): the password is masked until tapped. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContentBody(dock: DockUiModel) {
    var revealed by remember(dock.raw) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val content = dock.content
        if (content is Wifi) {
            LabeledValue(stringResource(R.string.field_network), content.ssid, selectable = true)
        }
        dock.fields.forEach { field -> FieldRow(field, revealed) { revealed = !revealed } }
        val fullText = when (content) {
            is Wifi -> null
            is Otp, is Passkey -> dock.title // never stored; if one ever shows up, do not print its secret
            is Barcode -> content.number
            else -> content.raw
        }
        if (fullText != null) {
            SelectionContainer {
                Text(
                    fullText,
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun FieldRow(field: DockField, revealed: Boolean, onToggleReveal: () -> Unit) {
    val value = when {
        field.sensitive && !revealed -> Wifi.MASK
        field.kind == FieldKind.SECURITY && field.value == "NONE" -> stringResource(R.string.security_open)
        field.kind == FieldKind.HIDDEN_NETWORK -> stringResource(R.string.field_hidden_yes)
        else -> field.value
    }
    Column(
        modifier = if (field.sensitive) {
            Modifier.clickable(onClickLabel = stringResource(R.string.tap_to_reveal), onClick = onToggleReveal)
        } else Modifier,
    ) {
        Text(
            stringResource(field.kind.stringRes()),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = if (field.kind == FieldKind.AMOUNT) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
            fontFamily = if (field.kind == FieldKind.IBAN || field.kind == FieldKind.PASSWORD) FontFamily.Monospace else null,
            fontWeight = if (field.kind == FieldKind.AMOUNT) FontWeight.Bold else null,
        )
    }
}

@Composable
private fun NotesSection(entry: HistoryEntry, onSave: (String) -> Unit) {
    var notes by rememberSaveable(entry.id) { mutableStateOf(entry.notes.orEmpty()) }
    val dirty = notes.trim() != entry.notes.orEmpty().trim()
    SectionCard(title = stringResource(R.string.history_detail_notes)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(2_000) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                placeholder = { Text(stringResource(R.string.history_detail_notes_hint)) },
            )
            if (dirty) {
                FilledTonalButton(onClick = { onSave(notes) }, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.history_detail_notes_save))
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String, selectable: Boolean = false) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selectable) SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
        else Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Callout(text: String, severe: Boolean) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (severe) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (severe) {
                Icon(ScanIcons.Warning, contentDescription = stringResource(R.string.cd_warning), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
