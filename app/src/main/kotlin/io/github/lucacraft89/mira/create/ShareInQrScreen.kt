// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.QrDecoder
import io.github.lucacraft89.mira.core.qrgen.QrStyle

/**
 * Entry for text / URLs shared into Mira (`ACTION_SEND text/plain`): opens straight to the
 * fullscreen QR (brightness up) with Save / Share / Edit style.
 *
 * @param text the shared text; a lone http(s) URL is treated as a URL, anything else as text.
 * @param onClose leave the screen (back / close).
 * @param sink history hook, called by "Save".
 * @param initialStyle optional look to start from (e.g. a saved default).
 * @param saveAsPng when true the first button exports a PNG (at the export sheet's resolution)
 *   instead of recording to history: used when the code already comes from history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareInQrScreen(
    text: String,
    onClose: () -> Unit,
    sink: CreatedSink = CreatedSink.NoOp,
    onSaved: (text: String, type: CreateType) -> Unit = { _, _ -> },
    presetStore: PresetStore? = null,
    shareUris: ShareUriProvider = ShareUriProvider.None,
    decoder: QrDecoder? = null,
    initialStyle: QrStyle? = null,
    saveAsPng: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val controller = rememberCreateController(CreateDraft.forSharedText(text, initialStyle), presetStore, decoder)
    val snackbar = remember { SnackbarHostState() }
    val actions = rememberQrExportActions({ controller.exportSource() }, shareUris, controller::post)
    CreateMessageEffect(controller, snackbar, actions)
    val pickLogo = rememberLogoPicker(controller)
    val presets by controller.presets.collectAsState()

    var editing by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }

    val ready = controller.ready
    val style = ready?.style ?: controller.draft.toStyle()

    Box(modifier) {
        FullscreenQrScreen(
            text = ready?.text ?: text,
            style = style,
            ec = controller.draft.effectiveEc,
            logo = controller.logo,
            onClose = onClose,
        ) {
            if (saveAsPng) {
                FilledTonalButton(onClick = { actions.savePng() }, enabled = ready != null && !actions.busy) {
                    Text(stringResource(R.string.create_export_png))
                }
            } else {
                FilledTonalButton(onClick = {
                    ready?.let {
                        sink.record(it.text, it.type)
                        onSaved(it.text, it.type)
                        controller.post(UiMessage(CreateMessage.SAVED_TO_HISTORY))
                    }
                }, enabled = ready != null) { Text(stringResource(R.string.create_save)) }
            }
            FilledTonalButton(onClick = { sharing = true }, enabled = ready != null) {
                Text(stringResource(R.string.create_share))
            }
            FilledTonalButton(onClick = { editing = true }) { Text(stringResource(R.string.create_edit_style)) }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    if (sharing && ready != null) ExportSheet(actions) { sharing = false }
    if (editing) {
        ModalBottomSheet(onDismissRequest = { editing = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                GuardBadge(controller.guard, Modifier.fillMaxWidth())
                StyleEditor(
                    draft = controller.draft,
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
    }
}
