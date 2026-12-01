// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan.debug

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.lucacraft89.mira.core.scanner.debug.DebugQuads
import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.StatsHistory
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import io.github.lucacraft89.mira.ui.theme.MiraTheme

object FakeDebug {
    private fun wave(base: Float, amp: Float) = List(90) { i -> base + amp * kotlin.math.sin(i / 6f) }

    val stats = DebugStats(
        analysisFps = 29.8f, analysisMsAvg = 11.2f, analysisMsMax = 24f, downsampleMsAvg = 2.1f, motionMsAvg = 3.4f,
        motionOkPercent = 93f, motionInliersAvg = 41f, motionConfidenceAvg = 0.8f, decodeMsAvg = 38f, decodeMsMax = 71f,
        decodesPerSecond = 9f, decodePath = "A8 luma", frameAgeMsAvg = 45f, frameAgeKnown = true,
        decodeLatencyMsAvg = 92f, analysisResolution = "1920x1080", cropAndRotation = "crop 0,0 rot 90",
        viewSize = "1080x2400", zoomRatio = 2f, lastAutoZoom = "1.0 -> 2.0", trackedCodes = 1, phase = "Tracking",
        velocityX = 120f, velocityY = -35f, appliedLeadMs = 85f,
        inertialState = "active", gyroGainX = 0.98f, gyroGainY = 1.03f, gyroGainRoll = 1.01f, gyroHz = 200f,
        focalPx = 1450f, focalSource = "camera2 intrinsics", resyncErrorPxAvg = 6.5f, resyncErrorPxMax = 18f,
        fpsRange = "30-30",
        history = StatsHistory(wave(30f, 2f), wave(11f, 4f), wave(38f, 12f), wave(45f, 6f)),
    )

    val quads = DebugQuads(
        raw = listOf(listOf(Point(300f, 600f), Point(700f, 610f), Point(690f, 1000f), Point(310f, 990f))),
        reckoned = listOf(listOf(Point(320f, 610f), Point(720f, 620f), Point(710f, 1010f), Point(330f, 1000f))),
    )
}

@Preview(showBackground = true, backgroundColor = 0xFF303030, widthDp = 380, heightDp = 800)
@Composable
private fun DebugOverlayPreview() {
    MiraTheme {
        var tuning by remember { mutableStateOf(TrackingTuning(debugEnabled = true)) }
        Box(Modifier.fillMaxSize().padding(8.dp)) {
            DebugQuadsLayer(FakeDebug.quads)
            DebugOverlay(FakeDebug.stats, tuning, { tuning = it }, {})
        }
    }
}
