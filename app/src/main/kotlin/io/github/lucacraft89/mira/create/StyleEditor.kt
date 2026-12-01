// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EcLevel
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import kotlin.math.roundToInt

/** Preset colours taken from the (light) dynamic colour scheme; black / white are always first. */
@Composable
private fun rememberColorPresets(): Pair<List<Int>, List<Int>> {
    val context = LocalContext.current
    return remember(context) {
        val scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicLightColorScheme(context) else lightColorScheme()
        val fg = listOf(
            0xFF000000.toInt(), scheme.primary.toArgb(), scheme.secondary.toArgb(), scheme.tertiary.toArgb(),
            scheme.onPrimaryContainer.toArgb(), scheme.error.toArgb(),
        )
        val bg = listOf(
            0xFFFFFFFF.toInt(), scheme.primaryContainer.toArgb(), scheme.secondaryContainer.toArgb(),
            scheme.tertiaryContainer.toArgb(), scheme.surfaceVariant.toArgb(), scheme.surface.toArgb(),
        )
        fg.distinct() to bg.distinct()
    }
}

/** Full style editor (SPEC section 5). Stateless: edits go through [onEdit]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StyleEditor(
    draft: CreateDraft,
    onEdit: ((CreateDraft) -> CreateDraft) -> Unit,
    presets: List<StylePreset>,
    onApplyPreset: (StylePreset) -> Unit,
    onSavePreset: (String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onPickLogo: () -> Unit,
    onRemoveLogo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (fgPresets, bgPresets) = rememberColorPresets()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---- presets ----
        SectionTitle(R.string.create_s_presets)
        PresetsSection(presets, onApplyPreset, onSavePreset, onDeletePreset)
        HorizontalDivider()

        // ---- colours ----
        SectionTitle(R.string.create_s_foreground)
        ColorRow(draft.foreground, fgPresets, R.string.create_s_foreground) { c -> onEdit { it.copy(foreground = c) } }
        SectionTitle(R.string.create_s_background)
        ColorRow(draft.background, bgPresets, R.string.create_s_background) { c -> onEdit { it.copy(background = c) } }

        // ---- gradient ----
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(R.string.create_s_gradient, Modifier.weight(1f))
            Switch(draft.gradientEnabled, { on -> onEdit { it.copy(gradientEnabled = on) } })
        }
        if (draft.gradientEnabled) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GradientKind.entries.forEach { k ->
                    FilterChip(
                        selected = draft.gradientKind == k,
                        onClick = { onEdit { it.copy(gradientKind = k) } },
                        label = { Text(stringResource(k.stringRes())) },
                    )
                }
            }
            Text(stringResource(R.string.create_s_gradient_start), style = MaterialTheme.typography.labelLarge)
            ColorRow(draft.gradientStart, fgPresets, R.string.create_s_gradient_start) { c -> onEdit { it.copy(gradientStart = c) } }
            Text(stringResource(R.string.create_s_gradient_end), style = MaterialTheme.typography.labelLarge)
            ColorRow(draft.gradientEnd, fgPresets, R.string.create_s_gradient_end) { c -> onEdit { it.copy(gradientEnd = c) } }
            if (draft.gradientKind == GradientKind.LINEAR) {
                LabeledSlider(
                    stringResource(R.string.create_s_angle), draft.gradientAngle, 0f..360f,
                    valueText = "${draft.gradientAngle.roundToInt()}°",
                ) { a -> onEdit { it.copy(gradientAngle = a.roundToInt().toFloat()) } }
            }
        }
        HorizontalDivider()

        // ---- shapes ----
        SectionTitle(R.string.create_s_dots)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DotShape.entries.forEach { s ->
                FilterChip(draft.dotShape == s, { onEdit { it.copy(dotShape = s) } }, { Text(stringResource(s.stringRes())) })
            }
        }
        SectionTitle(R.string.create_s_eye_frame)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EyeFrameShape.entries.forEach { s ->
                FilterChip(draft.eyeFrameShape == s, { onEdit { it.copy(eyeFrameShape = s) } }, { Text(stringResource(s.stringRes())) })
            }
        }
        SectionTitle(R.string.create_s_eye_ball)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EyeBallShape.entries.forEach { s ->
                FilterChip(draft.eyeBallShape == s, { onEdit { it.copy(eyeBallShape = s) } }, { Text(stringResource(s.stringRes())) })
            }
        }
        HorizontalDivider()

        // ---- logo ----
        SectionTitle(R.string.create_s_logo)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onPickLogo) {
                Text(stringResource(if (draft.logo == null) R.string.create_logo_pick else R.string.create_logo_change))
            }
            if (draft.logo != null) {
                OutlinedButton(onClick = onRemoveLogo) { Text(stringResource(R.string.create_logo_remove)) }
            }
        }
        draft.logo?.let { logo ->
            LabeledSlider(
                stringResource(R.string.create_s_logo_size), logo.size, LogoDraft.SIZE_MIN..LogoDraft.SIZE_MAX,
                valueText = "${(logo.size * 100).roundToInt()}%",
            ) { v -> onEdit { it.copy(logo = it.logo?.copy(size = v)) } }
            LabeledSlider(
                stringResource(R.string.create_s_logo_padding), logo.padding, LogoDraft.PADDING_MIN..LogoDraft.PADDING_MAX,
                valueText = "${(logo.padding * 100).roundToInt()}%",
            ) { v -> onEdit { it.copy(logo = it.logo?.copy(padding = v)) } }
            Text(
                stringResource(R.string.create_logo_ec_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider()

        // ---- quiet zone & EC ----
        LabeledSlider(
            stringResource(R.string.create_s_quiet), draft.quietZone.toFloat(), 0f..8f,
            valueText = stringResource(R.string.create_modules_fmt, draft.quietZone), steps = 7,
        ) { v -> onEdit { it.copy(quietZone = v.roundToInt()) } }

        SectionTitle(R.string.create_s_ec)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EcLevel.entries.forEach { level ->
                FilterChip(
                    selected = draft.effectiveEc == level,
                    onClick = { onEdit { it.copy(ec = level) } },
                    enabled = draft.logo == null,
                    label = { Text(ecLabel(level)) },
                )
            }
        }
        if (draft.logo != null) {
            Text(
                stringResource(R.string.create_ec_forced),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun ecLabel(l: EcLevel) = when (l) {
    EcLevel.L -> "L 7%"
    EcLevel.M -> "M 15%"
    EcLevel.Q -> "Q 25%"
    EcLevel.H -> "H 30%"
}

@Composable
private fun SectionTitle(res: Int, modifier: Modifier = Modifier) {
    Text(stringResource(res), modifier, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorRow(selected: Int, presets: List<Int>, nameRes: Int, onPick: (Int) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val opaqueSel = ColorMath.opaque(selected)
    val isPreset = presets.any { ColorMath.opaque(it) == opaqueSel }
    val desc = stringResource(nameRes)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEach { c ->
            ColorSwatch(c, ColorMath.opaque(c) == opaqueSel, { onPick(ColorMath.opaque(c)) }, "$desc ${ColorMath.toHex(c)}")
        }
        // The custom swatch shows the current colour when it is not one of the presets.
        ColorSwatch(
            if (isPreset) 0xFFFFFFFF.toInt() else opaqueSel, !isPreset, { picking = true },
            stringResource(R.string.create_color_custom),
        )
    }
    if (picking) {
        ColorPickerDialog(opaqueSel, { picking = false }) { c ->
            picking = false
            onPick(c)
        }
    }
}

@Composable
private fun PresetsSection(
    presets: List<StylePreset>,
    onApply: (StylePreset) -> Unit,
    onSave: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    if (presets.isEmpty()) {
        Text(
            stringResource(R.string.create_presets_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    presets.forEach { p ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                p.name,
                Modifier
                    .weight(1f)
                    .clickable { onApply(p) }
                    .padding(vertical = 10.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
            TextButton(onClick = { onDelete(p.id) }) { Text(stringResource(R.string.create_preset_delete)) }
        }
    }
    OutlinedButton(onClick = { naming = true }) { Text(stringResource(R.string.create_preset_save)) }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.create_preset_save)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(PresetRules.MAX_NAME) },
                    label = { Text(stringResource(R.string.create_preset_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { onSave(name); naming = false },
                    enabled = PresetRules.normalizeName(name).isNotEmpty(),
                ) { Text(stringResource(R.string.create_ok)) }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(stringResource(R.string.create_cancel)) } },
        )
    }
}
