// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.parser.Passkey

/** Callbacks of the dock. */
class DockCallbacks(
    val onPrimary: () -> Unit,
    val onCopy: () -> Unit,
    val onShare: () -> Unit,
    val onCopyRaw: () -> Unit,
    val onShareRaw: () -> Unit,
    val onDismiss: () -> Unit,
    val onNextGalleryCode: () -> Unit,
)

/**
 * The sticky bottom dock (or side rail). [sideRail] only changes the shape and insets; the caller positions it.
 * Content swaps with a scale/fade, and the type badge morphs between shapes.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalAnimationApi::class)
@Composable
fun ScanDock(
    model: DockUiModel,
    galleryPosition: Pair<Int, Int>?,
    fromGallery: Boolean,
    sideRail: Boolean,
    callbacks: DockCallbacks,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets(0),
) {
    val haptic = LocalHapticFeedback.current
    var menuOpen by remember { mutableStateOf(false) }
    var showRaw by remember(model.raw) { mutableStateOf(false) }
    val moreLabel = stringResource(R.string.cd_more)
    val shape = if (sideRail) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    Surface(
        modifier = modifier.swipeToDismiss(vertical = !sideRail, onDismiss = callbacks.onDismiss),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Box(
            Modifier
                .windowInsetsPadding(insets)
                .pointerInput(Unit) {
                    detectTapGestures(onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuOpen = true
                    })
                }
                .semantics {
                    customActions = listOf(CustomAccessibilityAction(moreLabel) { menuOpen = true; true })
                    // A screen reader announces a newly docked code instead of leaving the user to search for it.
                    liveRegion = LiveRegionMode.Polite
                },
        ) {
            AnimatedContent(
                targetState = model,
                contentKey = { it.raw },
                transitionSpec = {
                    (fadeIn(spring(stiffness = 400f)) + scaleIn(spring(stiffness = 400f), initialScale = 0.92f)) togetherWith
                        (fadeOut(spring(stiffness = 600f)) + scaleOut(spring(stiffness = 600f), targetScale = 0.96f))
                },
                label = "dock-content",
            ) { m ->
                DockBody(m, galleryPosition, fromGallery, callbacks)
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    val canRaw = model.content !is Passkey
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.more_copy_raw)) },
                        enabled = canRaw,
                        onClick = { menuOpen = false; callbacks.onCopyRaw() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.more_share)) },
                        enabled = canRaw,
                        onClick = { menuOpen = false; callbacks.onShareRaw() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.more_view_raw)) },
                        enabled = canRaw,
                        onClick = { menuOpen = false; showRaw = true },
                    )
                }
            }
        }
    }

    if (showRaw) {
        AlertDialog(
            onDismissRequest = { showRaw = false },
            title = { Text(stringResource(R.string.raw_title)) },
            text = {
                SelectionContainer {
                    Text(
                        model.raw,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showRaw = false }) { Text(stringResource(R.string.raw_close)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun DockBody(
    model: DockUiModel,
    galleryPosition: Pair<Int, Int>?,
    fromGallery: Boolean,
    callbacks: DockCallbacks,
) {
    var expanded by remember(model.raw) { mutableStateOf(false) }
    var revealed by remember(model.raw) { mutableStateOf(false) }
    val warn = model.warnings.isNotEmpty() || model.isBlocked
    val isLink = model.link != null

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MorphBadge(model.typeLabel, warn = warn)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(model.typeLabel.stringRes()),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (fromGallery) {
                    val text = galleryPosition?.let { stringResource(R.string.gallery_position, it.first, it.second) }
                        ?: stringResource(R.string.gallery_single)
                    Text(
                        text,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = if (galleryPosition != null) Modifier.clickable(
                            onClickLabel = stringResource(R.string.cd_next_code),
                            onClick = callbacks.onNextGalleryCode,
                        ) else Modifier,
                    )
                }
            }
        }

        if (model.warnings.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                model.warnings.forEach { WarningChip(stringResource(it.stringRes())) }
            }
        }

        // Title: registrable domain LARGE for links, otherwise a regular headline.
        val titleColor = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        if (isLink) {
            Text(
                model.title,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            val maxLines = if (model.expandable && !expanded) 4 else Int.MAX_VALUE
            Text(
                model.title,
                style = if (model.content is io.github.lucacraft89.mira.core.parser.PlainText) MaterialTheme.typography.bodyLarge
                else MaterialTheme.typography.headlineSmall,
                fontWeight = if (model.content is io.github.lucacraft89.mira.core.parser.PlainText) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (model.expandable) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.show_less else R.string.show_more))
                }
            }
        }
        model.subtitle?.let {
            Text(
                it,
                style = if (isLink) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        model.fields.forEach { f -> FieldRow(f, revealed) { revealed = !revealed } }

        model.notices.forEach { n ->
            NoticeBox(stringResource(n.stringRes()), severe = n != DockNotice.OTP_NEVER_SAVED)
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = callbacks.onPrimary,
                enabled = model.primaryEnabled,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) {
                Text(stringResource(model.primary.stringRes()), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (model.canCopy && model.primary != DockAction.COPY && model.primary != DockAction.COPY_PASSWORD) {
                FilledTonalIconButton(onClick = callbacks.onCopy) {
                    Icon(ScanIcons.Copy, contentDescription = stringResource(R.string.cd_copy))
                }
            }
            if (model.canShare) {
                FilledTonalIconButton(onClick = callbacks.onShare) {
                    Icon(ScanIcons.Share, contentDescription = stringResource(R.string.cd_share))
                }
            }
            FilledTonalIconButton(onClick = callbacks.onDismiss) {
                Icon(ScanIcons.Close, contentDescription = stringResource(R.string.cd_dismiss))
            }
        }
    }
}

@Composable
private fun FieldRow(field: DockField, revealed: Boolean, onToggleReveal: () -> Unit) {
    val label = stringResource(field.kind.stringRes())
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val value = when {
            field.sensitive && !revealed -> io.github.lucacraft89.mira.core.parser.Wifi.MASK
            field.kind == FieldKind.SECURITY && field.value == "NONE" -> stringResource(R.string.security_open)
            field.kind == FieldKind.HIDDEN_NETWORK -> stringResource(R.string.field_hidden_yes)
            else -> field.value
        }
        val style = when (field.kind) {
            FieldKind.AMOUNT -> MaterialTheme.typography.headlineSmall
            FieldKind.IBAN -> MaterialTheme.typography.titleMedium
            else -> MaterialTheme.typography.bodyLarge
        }
        Text(
            value,
            style = style,
            fontFamily = if (field.kind == FieldKind.IBAN || field.kind == FieldKind.PASSWORD) FontFamily.Monospace else null,
            fontWeight = if (field.kind == FieldKind.AMOUNT) FontWeight.Bold else null,
            modifier = if (field.sensitive) Modifier.clickable(
                onClickLabel = stringResource(R.string.tap_to_reveal),
                onClick = onToggleReveal,
            ) else Modifier,
        )
    }
}

@Composable
private fun WarningChip(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ScanIcons.Warning, contentDescription = stringResource(R.string.cd_warning), modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun NoticeBox(text: String, severe: Boolean) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (severe) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
    }
}
