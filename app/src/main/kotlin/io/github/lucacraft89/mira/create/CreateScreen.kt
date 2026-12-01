// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.QrDecoder
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch

/** Creates the controller shared by [CreateScreen] and [ShareInQrScreen] and starts its pipelines. */
@Composable
internal fun rememberCreateController(
    initial: CreateDraft,
    presetStore: PresetStore?,
    decoder: QrDecoder?,
): CreateController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = presetStore ?: remember(context) { DataStorePresetStore.from(context) }
    val dec = decoder ?: remember { ZxingCppQrDecoder() }
    val controller = remember(scope, store, dec) { CreateController(initial, scope, dec, store) }
    LaunchedEffect(controller) { controller.run() }
    return controller
}

/** Photo Picker for the centre logo; returns the launcher function. */
@Composable
internal fun rememberLogoPicker(controller: CreateController): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bitmap = LogoLoader.load(context, uri)
                if (bitmap == null) controller.post(UiMessage(CreateMessage.LOGO_FAILED)) else controller.applyLogo(bitmap)
            }
        }
    }
    return { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/**
 * Create screen: type selection, per-type form, live QR preview, full style editor with the
 * scannability guard, fullscreen display and export.
 *
 * @param onBack leave the screen.
 * @param onSaved called after "Save" with the payload text and type (after [sink]).
 * @param sink history hook, [CreatedSink.NoOp] by default.
 * @param presetStore style presets; defaults to a DataStore-backed store.
 * @param shareUris provider for sharing the PNG itself, see [ShareUriProvider].
 * @param decoder guard decoder; defaults to [ZxingCppQrDecoder].
 * @param initialDraft optional pre-filled draft.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateScreen(
    onBack: () -> Unit,
    onSaved: (text: String, type: CreateType) -> Unit = { _, _ -> },
    sink: CreatedSink = CreatedSink.NoOp,
    presetStore: PresetStore? = null,
    shareUris: ShareUriProvider = ShareUriProvider.None,
    decoder: QrDecoder? = null,
    initialDraft: CreateDraft = CreateDraft(),
    modifier: Modifier = Modifier,
) {
    val controller = rememberCreateController(initialDraft, presetStore, decoder)
    val snackbar = remember { SnackbarHostState() }
    val actions = rememberQrExportActions({ controller.exportSource() }, shareUris, controller::post)
    CreateMessageEffect(controller, snackbar, actions)
    val pickLogo = rememberLogoPicker(controller)

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var exporting by rememberSaveable { mutableStateOf(false) }

    val draft = controller.draft
    val outcome = controller.outcome
    val presets by controller.presets.collectAsState()

    fun save() {
        val r = controller.ready
        if (r == null) {
            controller.showRequired = true
        } else {
            sink.record(r.text, r.type)
            onSaved(r.text, r.type)
            controller.post(UiMessage(CreateMessage.SAVED_TO_HISTORY))
        }
    }

    val ready = controller.ready
    LaunchedEffect(ready == null) { if (ready == null) fullscreen = false }
    Box(modifier) {
    if (fullscreen && ready != null) {
        FullscreenQrScreen(
            text = ready.text,
            style = ready.style,
            ec = draft.effectiveEc,
            logo = controller.logo,
            onClose = { fullscreen = false },
        ) {
            OutlinedButton(onClick = { save() }) { Text(stringResource(R.string.create_save)) }
            OutlinedButton(onClick = { exporting = true }) { Text(stringResource(R.string.create_export)) }
        }
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.create_title)) },
                    navigationIcon = {
                        val back = stringResource(R.string.create_cd_back)
                        IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = back }) {
                            Text("←", style = MaterialTheme.typography.titleLarge)
                        }
                    },
                )
            },
        ) { inner ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(inner)
                    .imePadding(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.size(150.dp), verticalArrangement = Arrangement.Center) {
                        if (ready != null) {
                            QrPreview(ready, controller.logo, Modifier.fillMaxWidth().aspectRatio(1f))
                        } else {
                            Text(
                                stringResource(
                                    if (outcome is BuildOutcome.TooLong) R.string.create_too_long else R.string.create_preview_empty,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    GuardBadge(controller.guard, Modifier.weight(1f))
                }
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.create_tab_content)) })
                    Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.create_tab_style)) })
                }
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (tab == 0) {
                        TypeSelector(draft.type, onSelect = { t -> controller.edit { it.copy(type = t) } })
                        val errors = (outcome as? BuildOutcome.Invalid)?.errors.orEmpty()
                        FormEditor(
                            type = draft.type,
                            form = draft.form,
                            errors = FormErrors.visible(errors, controller.showRequired),
                            onForm = { f -> controller.edit { it.copy(form = f) } },
                        )
                    } else {
                        StyleEditor(
                            draft = draft,
                            onEdit = { t -> controller.edit(t) },
                            presets = presets,
                            onApplyPreset = controller::applyPreset,
                            onSavePreset = controller::savePreset,
                            onDeletePreset = controller::deletePreset,
                            onPickLogo = pickLogo,
                            onRemoveLogo = { controller.applyLogo(null) },
                        )
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = { save() }, Modifier.weight(1f)) { Text(stringResource(R.string.create_save)) }
                    OutlinedButton(onClick = { fullscreen = true }, enabled = ready != null) {
                        Text(stringResource(R.string.create_fullscreen))
                    }
                    OutlinedButton(onClick = { exporting = true }, enabled = ready != null) {
                        Text(stringResource(R.string.create_export))
                    }
                }
            }
        }
    }
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
    if (exporting && ready != null) ExportSheet(actions) { exporting = false }
}
