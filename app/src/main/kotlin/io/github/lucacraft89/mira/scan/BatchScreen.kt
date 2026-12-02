// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.parser.JvmSpoofDetector
import io.github.lucacraft89.mira.core.parser.Wifi
import io.github.lucacraft89.mira.history.HistoryIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** The list of codes collected in batch mode, with copy, share and CSV export. Back returns to the scanner. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchScreen(viewModel: ScanViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val state by viewModel.batch.collectAsStateWithLifecycle()
    val resources = androidx.compose.ui.platform.LocalResources.current
    var menuOpen by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    // Batch mode was switched off elsewhere (or the process restarted into this route): nothing to show.
    val batch = state
    LaunchedEffect(batch == null) { if (batch == null) onBack() }
    if (batch == null) return

    fun say(res: Int) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(resources.getString(res))
    }

    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BatchExport.MIME_CSV)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bytes = BatchExport.csv(batch.entries)
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }.isSuccess
            }
            say(if (ok) R.string.batch_csv_saved else R.string.batch_csv_failed)
        }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(pluralStringResource(R.plurals.batch_codes, batch.distinct, batch.distinct))
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(HistoryIcons.ArrowBack, contentDescription = stringResource(R.string.batch_cd_back))
                    }
                },
                actions = {
                    androidx.compose.foundation.layout.Box {
                        IconButton(onClick = { menuOpen = true }, enabled = batch.entries.isNotEmpty()) {
                            Icon(ScanIcons.More, contentDescription = stringResource(R.string.batch_cd_more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.batch_clear)) },
                                onClick = { menuOpen = false; confirmClear = true },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val enabled = batch.entries.isNotEmpty()
                OutlinedButton(
                    onClick = {
                        copyText(context, BatchExport.text(batch.entries), sensitive = batch.entries.any(::isSensitive))
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) say(R.string.batch_copied)
                    },
                    enabled = enabled, modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.batch_copy)) }
                OutlinedButton(
                    onClick = { shareText(context, BatchExport.text(batch.entries)) },
                    enabled = enabled, modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.batch_share)) }
                OutlinedButton(
                    onClick = { saveCsv.launch(BatchExport.fileName(LocalDate.now())) },
                    enabled = enabled, modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.batch_csv)) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.batch_count_repeats)) },
                supportingContent = { Text(stringResource(R.string.batch_count_repeats_summary)) },
                trailingContent = { Switch(checked = batch.countRepeats, onCheckedChange = viewModel::setBatchCountRepeats) },
            )
            HorizontalDivider()
            if (batch.entries.isEmpty()) {
                Text(
                    stringResource(R.string.batch_list_empty),
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    // Newest first: that is what the person just scanned.
                    items(batch.entries.asReversed(), key = { it.text }) { entry ->
                        BatchRow(entry, showCount = batch.countRepeats, onRemove = { viewModel.removeFromBatch(entry.text) })
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.batch_clear_title)) },
            text = { Text(stringResource(R.string.batch_clear_body)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; viewModel.clearBatch() }) { Text(stringResource(R.string.batch_clear)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.batch_cancel)) } },
        )
    }
}

@Composable
private fun BatchRow(entry: BatchEntry, showCount: Boolean, onRemove: () -> Unit) {
    val model = remember(entry.code) { DockModels.build(entry.code, JvmSpoofDetector) }
    ListItem(
        overlineContent = { Text(stringResource(model.typeLabel.stringRes())) },
        headlineContent = { Text(model.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = model.subtitle?.let { sub -> { Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showCount && entry.count > 1) {
                    Text("×${entry.count}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 4.dp))
                }
                IconButton(onClick = onRemove) {
                    Icon(
                        ScanIcons.Close, contentDescription = stringResource(R.string.batch_cd_remove, model.title),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
    )
}

private fun isSensitive(e: BatchEntry): Boolean = ContentParser.parse(e.text, e.code.format) is Wifi

private fun copyText(context: Context, text: String, sensitive: Boolean) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(null, text)
    if (sensitive) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE
                else "android.content.extra.IS_SENSITIVE",
                true,
            )
        }
    }
    cm.setPrimaryClip(clip)
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
