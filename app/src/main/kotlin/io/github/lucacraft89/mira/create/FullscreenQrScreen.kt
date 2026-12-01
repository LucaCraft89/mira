// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.R
import io.github.lucacraft89.mira.core.qrgen.EcLevel
import io.github.lucacraft89.mira.core.qrgen.QrEncoder
import io.github.lucacraft89.mira.core.qrgen.QrGeometry
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import io.github.lucacraft89.mira.core.qrgen.ScannabilityGuard

/**
 * Full-screen QR for scanning off the display. Window brightness is at maximum while this is
 * in composition (restored on exit) and the screen stays on.
 *
 * @param text the exact payload to encode.
 * @param ec requested EC level; raised to H by the encoder when [style] has a logo.
 * @param actions extra buttons shown at the bottom (Save / Share / Edit style ...).
 */
@Composable
fun FullscreenQrScreen(
    text: String,
    style: QrStyle,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    ec: EcLevel = EcLevel.M,
    logo: Bitmap? = null,
    actions: @Composable () -> Unit = {},
) {
    MaxBrightnessEffect()
    BackHandler(onBack = onClose)

    val scene = remember(text, style, ec) {
        try {
            QrGeometry.scene(QrEncoder.encode(text, ec, style.quietZoneModules, style.logo), style)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
    val image = remember(logo) { logo?.asImageBitmap() }
    // A transparent background would show the dark theme through the code; flatten on white.
    val pageColor = Color(ScannabilityGuard.composite(style.background, 0xFFFFFFFF.toInt()))

    Box(modifier.fillMaxSize().background(pageColor)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(Modifier.fillMaxWidth().padding(8.dp)) {
                FilledTonalButton(onClick = onClose) { Text(stringResource(R.string.create_close)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (scene != null) {
                    QrView(
                        scene = scene,
                        style = style,
                        logo = image,
                        modifier = Modifier
                            .padding(8.dp)
                            .aspectRatio(1f),
                    )
                } else {
                    Text(stringResource(R.string.create_too_long), color = Color.Black)
                }
            }
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) { actions() }
            }
        }
    }
}
