// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R

/** A round colour chip; [selected] draws a thick ring. */
@Composable
fun ColorSwatch(argb: Int, selected: Boolean, onClick: () -> Unit, description: String, modifier: Modifier = Modifier) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color(argb))
            .border(BorderStroke(if (selected) 3.dp else 1.dp, ring), CircleShape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
    )
}

/** Hue / saturation / value sliders plus a hex field. Returns an opaque colour. */
@Composable
fun ColorPickerDialog(
    initial: Int,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    val hsv0 = remember(initial) { ColorMath.toHsv(initial) }
    var h by remember { mutableFloatStateOf(hsv0.h) }
    var s by remember { mutableFloatStateOf(hsv0.s) }
    var v by remember { mutableFloatStateOf(hsv0.v) }
    var hex by remember { mutableStateOf(ColorMath.toHex(initial)) }
    val color = ColorMath.fromHsv(h, s, v)

    fun fromSliders(nh: Float = h, ns: Float = s, nv: Float = v) {
        h = nh; s = ns; v = nv
        hex = ColorMath.toHex(ColorMath.fromHsv(nh, ns, nv))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.create_picker_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(color))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
                )
                LabeledSlider(stringResource(R.string.create_picker_hue), h, 0f..360f) { fromSliders(nh = it) }
                LabeledSlider(stringResource(R.string.create_picker_saturation), s, 0f..1f) { fromSliders(ns = it) }
                LabeledSlider(stringResource(R.string.create_picker_value), v, 0f..1f) { fromSliders(nv = it) }
                OutlinedTextField(
                    value = hex,
                    onValueChange = { text ->
                        hex = text
                        ColorMath.parseHex(text)?.let {
                            val n = ColorMath.toHsv(it)
                            h = n.h; s = n.s; v = n.v
                        }
                    },
                    label = { Text(stringResource(R.string.create_picker_hex)) },
                    singleLine = true,
                    isError = ColorMath.parseHex(hex) == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(ColorMath.parseHex(hex) ?: color) }) { Text(stringResource(R.string.create_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.create_cancel)) }
        },
    )
}

@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String? = null,
    steps: Int = 0,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            if (valueText != null) Text(valueText, style = MaterialTheme.typography.labelMedium)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, enabled = enabled)
    }
}
