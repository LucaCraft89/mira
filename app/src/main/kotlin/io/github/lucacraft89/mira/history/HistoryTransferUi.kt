// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.core.data.ImportResult
import java.time.LocalDate

/** Callbacks to hook up to buttons (for example list rows in Settings). */
class HistoryTransferActions(
    val exportEncrypted: () -> Unit,
    val exportPlain: () -> Unit,
    val exportCsv: () -> Unit,
    val import: () -> Unit,
    /** True while a dialog is open or a transfer is running; disable the buttons. */
    val busy: Boolean,
)

/** Creates the ViewModel for [HistoryTransferSection] / [rememberHistoryTransfer]. */
@Composable
fun rememberHistoryTransferViewModel(store: HistoryStore): HistoryTransferViewModel {
    val context = LocalContext.current
    return viewModel(factory = HistoryTransferViewModel.Factory(store, context))
}

/**
 * Wires the SAF pickers, the password / warning / result dialogs and one-shot messages to [viewModel], and returns
 * the actions to call from your own UI.
 *
 * @param onMessage short status text ("History exported", "Couldn't write the file", ...): show it as a snackbar
 */
@Composable
fun rememberHistoryTransfer(viewModel: HistoryTransferViewModel, onMessage: (String) -> Unit): HistoryTransferActions {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val latestMessage by rememberUpdatedState(onMessage)
    val resources = LocalResources.current
    var importResult by remember { mutableStateOf<ImportResult?>(null) }

    val createEncrypted = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TransferNames.MIME_ENCRYPTED),
    ) { uri -> viewModel.onExportTarget(uri?.toString()) }
    val createPlain = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TransferNames.MIME_PLAIN),
    ) { uri -> viewModel.onExportTarget(uri?.toString()) }
    val createCsv = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TransferNames.MIME_CSV),
    ) { uri -> viewModel.onExportTarget(uri?.toString()) }
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> viewModel.onImportSource(uri?.toString()) }

    LaunchedEffect(ui) {
        when (val s = ui) {
            is TransferUi.LaunchExportPicker -> {
                viewModel.onExportPickerLaunched()
                if (s.csv) {
                    createCsv.launch(TransferNames.csvFileName(LocalDate.now()))
                } else {
                    val name = TransferNames.exportFileName(s.plain, LocalDate.now())
                    if (s.plain) createPlain.launch(name) else createEncrypted.launch(name)
                }
            }
            TransferUi.LaunchImportPicker -> {
                viewModel.onImportPickerLaunched()
                openDocument.launch(arrayOf("*/*"))
            }
            else -> Unit
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is TransferEvent.ExportDone ->
                    latestMessage(
                        resources.getString(
                            when {
                                event.csv -> R.string.history_export_csv_done
                                event.plain -> R.string.history_export_plain_done
                                else -> R.string.history_export_done
                            },
                        ),
                    )
                TransferEvent.ExportFailed -> latestMessage(resources.getString(R.string.history_export_failed))
                TransferEvent.ImportUnreadable -> latestMessage(resources.getString(R.string.history_import_unreadable))
                is TransferEvent.ImportFinished -> importResult = event.result
            }
        }
    }

    when (ui) {
        TransferUi.AskExportPassword -> ExportPasswordDialog(
            onConfirm = { pw, confirm -> viewModel.confirmExportPassword(pw, confirm) },
            onDismiss = viewModel::dismiss,
        )
        is TransferUi.AskPlainWarning -> PlainExportWarningDialog(
            onConfirm = viewModel::confirmPlainExport,
            onDismiss = viewModel::dismiss,
        )
        is TransferUi.AskImportPassword -> ImportPasswordDialog(
            wrong = (ui as TransferUi.AskImportPassword).wrong,
            onSubmit = viewModel::submitImportPassword,
            onDismiss = viewModel::cancelImport,
        )
        TransferUi.Working -> WorkingDialog()
        else -> Unit
    }
    importResult?.let { ImportResultDialog(it) { importResult = null } }

    return HistoryTransferActions(
        exportEncrypted = viewModel::startExport,
        exportPlain = viewModel::startExportPlain,
        exportCsv = viewModel::startExportCsv,
        import = viewModel::startImport,
        busy = ui != TransferUi.Idle,
    )
}

/**
 * Ready-made "Backup" block for the Settings screen: three tappable rows (encrypted export, unencrypted export,
 * import) with all dialogs and pickers wired.
 */
@Composable
fun HistoryTransferSection(
    store: HistoryStore,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HistoryTransferViewModel = rememberHistoryTransferViewModel(store),
) {
    val actions = rememberHistoryTransfer(viewModel, onMessage)
    Column(modifier) {
        Text(
            stringResource(R.string.history_transfer_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        TransferRow(
            icon = HistoryIcons.Upload,
            title = stringResource(R.string.history_export),
            summary = stringResource(R.string.history_export_summary),
            enabled = !actions.busy,
            onClick = actions.exportEncrypted,
        )
        TransferRow(
            icon = HistoryIcons.Upload,
            title = stringResource(R.string.history_export_plain),
            summary = stringResource(R.string.history_export_plain_summary),
            enabled = !actions.busy,
            onClick = actions.exportPlain,
        )
        TransferRow(
            icon = HistoryIcons.Upload,
            title = stringResource(R.string.history_export_csv),
            summary = stringResource(R.string.history_export_csv_summary),
            enabled = !actions.busy,
            onClick = actions.exportCsv,
        )
        TransferRow(
            icon = HistoryIcons.Download,
            title = stringResource(R.string.history_import),
            summary = stringResource(R.string.history_import_summary),
            enabled = !actions.busy,
            onClick = actions.import,
        )
    }
}

@Composable
private fun TransferRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------------------------------------------

@Composable
internal fun ExportPasswordDialog(
    onConfirm: (CharSequence, CharSequence) -> PasswordIssue?,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var showIssues by remember { mutableStateOf(false) }
    val issue = PasswordPolicy.check(password, confirm)
    val strength = PasswordPolicy.strength(password)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_export_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.history_export_dialog_body), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    value = password,
                    onChange = { password = it },
                    label = stringResource(R.string.history_password),
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    isError = showIssues && issue == PasswordIssue.TOO_SHORT,
                )
                StrengthMeter(strength)
                PasswordField(
                    value = confirm,
                    onChange = { confirm = it },
                    label = stringResource(R.string.history_password_confirm),
                    visible = visible,
                    onToggleVisible = null,
                    isError = showIssues && issue == PasswordIssue.MISMATCH,
                )
                if (showIssues && issue != null) {
                    Text(
                        when (issue) {
                            PasswordIssue.TOO_SHORT -> stringResource(R.string.history_password_too_short, PasswordPolicy.MIN_LENGTH)
                            PasswordIssue.MISMATCH -> stringResource(R.string.history_password_mismatch)
                        },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (onConfirm(password, confirm) != null) showIssues = true
            }) { Text(stringResource(R.string.history_export_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_cancel)) } },
    )
}

@Composable
private fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: (() -> Unit)?,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(256)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        isError = isError,
        label = { Text(label) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = onToggleVisible?.let {
            {
                IconButton(onClick = it) {
                    Icon(
                        if (visible) HistoryIcons.VisibilityOff else HistoryIcons.Visibility,
                        contentDescription = stringResource(if (visible) R.string.history_password_hide else R.string.history_password_show),
                    )
                }
            }
        },
    )
}

@Composable
private fun StrengthMeter(strength: PasswordStrength) {
    if (strength == PasswordStrength.EMPTY) return
    val (fraction, color, label) = when (strength) {
        PasswordStrength.WEAK -> Triple(0.33f, MaterialTheme.colorScheme.error, R.string.history_strength_weak)
        PasswordStrength.FAIR -> Triple(0.66f, MaterialTheme.colorScheme.tertiary, R.string.history_strength_fair)
        else -> Triple(1f, MaterialTheme.colorScheme.primary, R.string.history_strength_strong)
    }
    Column {
        LinearProgressIndicator(progress = { fraction }, color = color, modifier = Modifier.fillMaxWidth())
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
internal fun PlainExportWarningDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(io.github.lucacraft89.mira.scan.ScanIcons.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.history_plain_title)) },
        text = { Text(stringResource(R.string.history_plain_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.history_plain_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_cancel)) } },
    )
}

@Composable
internal fun ImportPasswordDialog(wrong: Boolean, onSubmit: (CharSequence) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_import_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.history_import_password_body), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    value = password,
                    onChange = { password = it },
                    label = stringResource(R.string.history_password),
                    visible = visible,
                    onToggleVisible = { visible = !visible },
                    isError = wrong,
                )
                if (wrong) {
                    Text(
                        stringResource(R.string.history_import_wrong_password),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(password) }, enabled = password.isNotEmpty()) {
                Text(stringResource(R.string.history_import_action))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_cancel)) } },
    )
}

@Composable
internal fun ImportResultDialog(result: ImportResult, onDismiss: () -> Unit) {
    val message = when (result) {
        is ImportResult.Success -> stringResource(R.string.history_import_success, result.added, result.merged)
        ImportResult.WrongPassword -> stringResource(R.string.history_import_wrong_password)
        ImportResult.Corrupt -> stringResource(R.string.history_import_corrupt)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_import_result_title)) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_ok)) } },
    )
}

@Composable
private fun WorkingDialog() {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.history_working))
            }
        },
    )
}
