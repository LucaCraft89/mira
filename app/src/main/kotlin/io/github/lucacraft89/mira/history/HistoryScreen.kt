// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.data.HistoryStore
import io.github.lucacraft89.mira.scan.InMemorySettings
import io.github.lucacraft89.mira.scan.ScanIcons
import io.github.lucacraft89.mira.scan.SettingsReader
import io.github.lucacraft89.mira.scan.stringRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * History entry point: the list, the lock screen and the detail screen with its own back handling.
 *
 * @param store the history store (the real one from core:data, or a FakeHistoryStore in previews)
 * @param onBack leave History (from the list; the detail view first returns to the list)
 * @param onShowAsQr receives the saved code's original text; the host shows it as a QR code (for example by
 *   opening the Create screen's output with that payload)
 * @param settings used by the detail screen's actions (Custom Tab preference)
 * @param viewModel list/lock ViewModel; the default is scoped to the closest ViewModelStoreOwner
 *
 * Install [HistoryAutoLock] once in the activity so the history locks when the app goes to the background.
 */
@Composable
fun HistoryScreen(
    store: HistoryStore,
    onBack: () -> Unit,
    onShowAsQr: (String) -> Unit,
    modifier: Modifier = Modifier,
    settings: SettingsReader = remember { InMemorySettings() },
    viewModel: HistoryViewModel = viewModel(factory = HistoryViewModel.Factory(store)),
) {
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    val id = openId
    BackHandler(enabled = id != null) { openId = null }
    if (id == null) {
        HistoryListScreen(viewModel = viewModel, onBack = onBack, onOpenEntry = { openId = it }, modifier = modifier)
    } else {
        HistoryDetailScreen(
            store = store,
            entryId = id,
            onBack = { openId = null },
            onShowAsQr = onShowAsQr,
            settings = settings,
            modifier = modifier,
        )
    }
}

/**
 * The list on its own (use this when your navigation shows the detail as a separate destination).
 *
 * @param onOpenEntry called with the entry id when a row is tapped; show [HistoryDetailScreen] for it
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HistoryListScreen(
    viewModel: HistoryViewModel,
    onBack: () -> Unit,
    onOpenEntry: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accessible by viewModel.accessible.collectAsStateWithLifecycle()
    val state by viewModel.list.collectAsStateWithLifecycle()
    val queryText by viewModel.queryText.collectAsStateWithLifecycle()
    val unlockError by viewModel.unlockError.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    // Relative labels refresh every 30 s.
    var now by remember { mutableLongStateOf(viewModel.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = viewModel.now()
        }
    }

    // A swipe-delete still pending when the screen goes away must not be lost.
    DisposableEffect(viewModel) { onDispose { viewModel.commitPendingDelete() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.commitPendingDelete()
        snackbar.currentSnackbarData?.dismiss()
    }

    val unlock = rememberUnlockAction(viewModel)
    AutoPromptOnEntry(accessible = accessible, prompt = unlock)

    val deletedText = stringResource(R.string.history_deleted)
    val undoText = stringResource(R.string.history_undo)
    val clearedText = stringResource(R.string.history_cleared)
    val onDelete: (Long) -> Unit = { id ->
        viewModel.requestDelete(id)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                message = deletedText,
                actionLabel = undoText,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.undoDelete(id) else viewModel.commitDelete(id)
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(HistoryIcons.ArrowBack, contentDescription = stringResource(R.string.history_cd_back))
                    }
                },
                actions = {
                    if (accessible) {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(ScanIcons.More, contentDescription = stringResource(R.string.history_cd_more))
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.history_menu_clear_all)) },
                                    enabled = !state.isEmpty,
                                    onClick = {
                                        menuOpen = false
                                        showClearDialog = true
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (!accessible) {
                HistoryLockScreen(error = unlockError, onUnlock = unlock)
            } else {
                Column(Modifier.fillMaxSize()) {
                    HistorySearchField(
                        value = queryText,
                        onChange = viewModel::onQueryChange,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    HistoryList(
                        state = state,
                        now = now,
                        zone = viewModel.zoneId(),
                        onOpen = onOpenEntry,
                        onTogglePin = { row -> viewModel.setPinned(row.id, !row.pinned) },
                        onDelete = onDelete,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.history_clear_title)) },
            text = { Text(stringResource(R.string.history_clear_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    viewModel.clearAll()
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        snackbar.showSnackbar(clearedText)
                    }
                }) { Text(stringResource(R.string.history_clear_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text(stringResource(R.string.history_cancel)) }
            },
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Lock
// ---------------------------------------------------------------------------------------------------------------

/** Returns a function that starts the biometric / device-credential prompt for the history key. */
@Composable
private fun rememberUnlockAction(viewModel: HistoryViewModel): () -> Unit {
    val context = LocalContext.current
    val title = stringResource(R.string.history_unlock_prompt_title)
    val subtitle = stringResource(R.string.history_unlock_prompt_subtitle)
    return {
        val activity = context.findFragmentActivity()
        if (activity == null) {
            viewModel.onUnlockError(UnlockError.UNAVAILABLE)
        } else {
            when (val step = viewModel.beginUnlock()) {
                is UnlockStep.Prompt -> HistoryBiometric.authenticate(
                    activity = activity,
                    cipher = step.cipher,
                    title = title,
                    subtitle = subtitle,
                    onAuthenticated = viewModel::finishUnlock,
                    onError = viewModel::onUnlockError,
                )
                UnlockStep.NotNeeded, UnlockStep.Failed -> Unit
            }
        }
    }
}

/** Prompts once when History is entered locked (and again after each re-lock), only while the app is in the foreground. */
@Composable
private fun AutoPromptOnEntry(accessible: Boolean, prompt: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var prompted by rememberSaveable { mutableStateOf(false) }
    val latestPrompt by androidx.compose.runtime.rememberUpdatedState(prompt)
    LaunchedEffect(accessible) {
        if (accessible) {
            prompted = false
        } else {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (!prompted) {
                    prompted = true
                    latestPrompt()
                }
            }
        }
    }
}

@Composable
fun HistoryLockScreen(error: UnlockError?, onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Icon(
                ScanIcons.Lock,
                contentDescription = null,
                modifier = Modifier.padding(20.dp).size(36.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Spacer(Modifier.size(20.dp))
        Text(
            stringResource(R.string.history_locked_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(8.dp))
        Text(
            stringResource(R.string.history_locked_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (error == UnlockError.FAILED || error == UnlockError.UNAVAILABLE) {
            Spacer(Modifier.size(12.dp))
            Text(
                stringResource(
                    if (error == UnlockError.FAILED) R.string.history_unlock_failed else R.string.history_unlock_unavailable,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.size(24.dp))
        Button(onClick = onUnlock) { Text(stringResource(R.string.history_unlock)) }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Search
// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun HistorySearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        placeholder = { Text(stringResource(R.string.history_search_hint)) },
        leadingIcon = { Icon(HistoryIcons.Search, contentDescription = null) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) {
                    Icon(ScanIcons.Close, contentDescription = stringResource(R.string.history_search_clear))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

// ---------------------------------------------------------------------------------------------------------------
// List
// ---------------------------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryList(
    state: HistoryListState,
    now: Long,
    zone: ZoneId,
    onOpen: (Long) -> Unit,
    onTogglePin: (HistoryRowModel) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.loaded && state.isEmpty) {
        HistoryEmptyState(query = state.query, modifier = modifier)
        return
    }
    val locale = LocalConfiguration.current.locales[0]
    val today = remember(now, zone) { HistoryGrouping.dayOf(now, zone) }
    LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        state.sections.forEach { section ->
            item(key = "header-" + section.key.toString(), contentType = "header") {
                SectionHeader(sectionTitle(section.key, today, locale))
            }
            items(section.rows, key = { it.id }, contentType = { "row" }) { row ->
                SwipeableRow(
                    row = row,
                    now = now,
                    zone = zone,
                    onOpen = { onOpen(row.id) },
                    onTogglePin = { onTogglePin(row) },
                    onDelete = { onDelete(row.id) },
                )
            }
        }
    }
}

@Composable
private fun sectionTitle(key: SectionKey, today: LocalDate, locale: Locale): String = when (key) {
    SectionKey.Pinned -> stringResource(R.string.history_section_pinned)
    is SectionKey.Day -> when (HistoryGrouping.dayKind(key.date, today)) {
        DayKind.TODAY -> stringResource(R.string.history_today)
        DayKind.YESTERDAY -> stringResource(R.string.history_yesterday)
        DayKind.OTHER -> HistoryGrouping.formatDate(key.date, locale)
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun HistoryEmptyState(query: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            if (query.isEmpty()) ScanIcons.History else HistoryIcons.Search,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(16.dp))
        if (query.isEmpty()) {
            Text(stringResource(R.string.history_empty_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(4.dp))
            Text(
                stringResource(R.string.history_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else {
            Text(
                stringResource(R.string.history_no_results, query),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableRow(
    row: HistoryRowModel,
    now: Long,
    zone: ZoneId,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    val dismissState = rememberSwipeToDismissBoxState()
    val deleteLabel = stringResource(R.string.history_cd_delete)
    SwipeToDismissBox(
        state = dismissState,
        onDismiss = { onDelete() },
        backgroundContent = {
            val toEnd = dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (toEnd) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(HistoryIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
        modifier = Modifier.semantics { customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true }) },
    ) {
        HistoryRow(row = row, now = now, zone = zone, onOpen = onOpen, onTogglePin = onTogglePin)
    }
}

@Composable
internal fun HistoryRow(
    row: HistoryRowModel,
    now: Long,
    zone: ZoneId,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = if (row.hasWarning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                contentColor = if (row.hasWarning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Icon(
                    ScanIcons.forType(row.typeLabel),
                    contentDescription = stringResource(row.typeLabel.stringRes()),
                    modifier = Modifier.padding(10.dp).size(22.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                row.subtitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Text(
                        relativeTimeText(RelativeTimes.of(row.lastSeenMs, now, zone)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (row.created) {
                        Spacer(Modifier.width(8.dp))
                        CreatedTag()
                    }
                }
            }
            IconButton(onClick = onTogglePin) {
                Icon(
                    if (row.pinned) HistoryIcons.Star else HistoryIcons.StarBorder,
                    contentDescription = stringResource(if (row.pinned) R.string.history_cd_unpin else R.string.history_cd_pin),
                    tint = if (row.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun CreatedTag() {
    Text(
        stringResource(R.string.history_created_tag),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
internal fun relativeTimeText(t: RelativeTime): String = when (t) {
    RelativeTime.JustNow -> stringResource(R.string.history_time_now)
    is RelativeTime.Minutes -> pluralStringResource(R.plurals.history_time_minutes, t.n, t.n)
    is RelativeTime.Hours -> pluralStringResource(R.plurals.history_time_hours, t.n, t.n)
    is RelativeTime.Days -> pluralStringResource(R.plurals.history_time_days, t.n, t.n)
    is RelativeTime.Date -> HistoryGrouping.formatDateShort(
        t.date,
        LocalConfiguration.current.locales[0],
    )
}
