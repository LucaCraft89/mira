// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan.debug

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning

private val PanelColor = Color(0xCC000000)
private val TextColor = Color(0xFFE8E8E8)
private val DimColor = Color(0xFFA0A0A0)
private val AccentColor = Color(0xFF7CE0A0)

private val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, lineHeight = 13.sp, color = TextColor)

/**
 * Compact floating debug panel. Only the panel itself consumes touches; the rest of the viewfinder is untouched.
 */
@Composable
fun DebugOverlay(
    stats: DebugStats,
    tuning: TrackingTuning,
    onTuning: (TrackingTuning) -> Unit,
    onCopyReport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = modifier.widthIn(max = 340.dp),
        color = PanelColor,
        shape = RoundedCornerShape(10.dp),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val f = DebugReport::f1
            val f2 = DebugReport::f2
            val ageText = if (stats.frameAgeKnown) "${f(stats.frameAgeMsAvg)}ms" else "?"
            Text(
                (if (expanded) "v " else "> ") + "DEBUG  " +
                    "${f(stats.analysisFps)}fps dec ${f(stats.decodeMsAvg)}ms " +
                    "mot ${f(stats.motionOkPercent)}% age $ageText",
                style = Mono.copy(color = AccentColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
            )
            if (expanded) {
                Section("Pipeline")
                Line("analysis fps", f(stats.analysisFps))
                Line("analysis ms", "avg ${f(stats.analysisMsAvg)} / max ${f(stats.analysisMsMax)}")
                Line("downsample ms", f(stats.downsampleMsAvg))
                Line("motion ms", f(stats.motionMsAvg))
                Line("motion ok", "${f(stats.motionOkPercent)} %")
                Line("motion via gyro", "${f(stats.motionGyroPercent)} %")
                Line("inliers", f(stats.motionInliersAvg))
                Line("confidence", f(stats.motionConfidenceAvg))

                Section("Decode")
                Line("decode ms", "avg ${f(stats.decodeMsAvg)} / max ${f(stats.decodeMsMax)}")
                Line("decodes/s", f(stats.decodesPerSecond))
                Line("path", stats.decodePath)
                Line("capture->result", "${f(stats.decodeLatencyMsAvg)} ms")

                Section("Latency")
                Line("frame age", "${f(stats.frameAgeMsAvg)} ms (${if (stats.frameAgeKnown) "known" else "unknown"})")
                Line("applied lead", "${f(stats.appliedLeadMs)} ms")
                Line("velocity", "vx ${f(stats.velocityX)} vy ${f(stats.velocityY)} px/s")
                Line("inertial", stats.inertialState)
                Line("gyro gain x/y/roll", "${f2(stats.gyroGainX)} / ${f2(stats.gyroGainY)} / ${f2(stats.gyroGainRoll)}")
                Line("gyro corr x/y", "${f2(stats.gyroCorrX)} / ${f2(stats.gyroCorrY)}")
                Line("gyro raw gain x/y", "${f2(stats.gyroRawGainX)} / ${f2(stats.gyroRawGainY)}")
                Line("gyro lag (learned)", "${DebugReport.f1(stats.gyroLagMs)} ms")
                Line("gyro Hz", f(stats.gyroHz))
                Line("focal", "${f(stats.focalPx)} px (${stats.focalSource})")

                Section("Geometry")
                Line("analysis", stats.analysisResolution)
                Line("crop/rotation", stats.cropAndRotation)
                Line("view", stats.viewSize)
                Line("zoom", "${f(stats.zoomRatio)}x")
                Line("last auto-zoom", stats.lastAutoZoom)
                Line("tracked codes", stats.trackedCodes.toString())
                Line("phase", stats.phase)
                Line("fps range", stats.fpsRange)
                Line("re-sync error", "avg ${f(stats.resyncErrorPxAvg)} / max ${f(stats.resyncErrorPxMax)} px")
                Text("dead-reckoning drift at each fresh decode", style = Mono.copy(color = DimColor, fontSize = 9.sp))

                Section("History")
                Sparkline("fps", stats.history.fps)
                Sparkline("analysis ms", stats.history.analysisMs)
                Sparkline("decode ms", stats.history.decodeMs)
                Sparkline("frame age ms", stats.history.frameAgeMs)

                Section("Tuning")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallChip("Motion", tuning.motionTracking) {
                        onTuning(tuning.copy(motionTracking = !tuning.motionTracking))
                    }
                    SmallChip("Prediction", tuning.prediction) {
                        onTuning(tuning.copy(prediction = !tuning.prediction))
                    }
                    SmallChip("Inertial (gyro)", tuning.inertial) {
                        onTuning(tuning.copy(inertial = !tuning.inertial))
                    }
                    SmallChip("In-frame outline", tuning.frameOverlay) {
                        onTuning(tuning.copy(frameOverlay = !tuning.frameOverlay))
                    }
                }
                Stepper("Display latency ms", "${tuning.displayLatencyMs}",
                    onMinus = {
                        onTuning(tuning.copy(displayLatencyMs = (tuning.displayLatencyMs - 10).coerceIn(TrackingTuning.MIN_DISPLAY_LATENCY_MS, TrackingTuning.MAX_DISPLAY_LATENCY_MS)))
                    },
                    onPlus = {
                        onTuning(tuning.copy(displayLatencyMs = (tuning.displayLatencyMs + 10).coerceIn(TrackingTuning.MIN_DISPLAY_LATENCY_MS, TrackingTuning.MAX_DISPLAY_LATENCY_MS)))
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Target fps (rebinds camera)", style = Mono, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val opts = TrackingTuning.TARGET_FPS_OPTIONS
                        val next = opts[(opts.indexOf(tuning.targetFps) + 1).mod(opts.size)]
                        onTuning(tuning.copy(targetFps = next))
                    }) { Text("${tuning.targetFps} >", style = Mono.copy(color = AccentColor)) }
                }
                Stepper("Lead ms", "${tuning.leadMs}",
                    onMinus = {
                        onTuning(tuning.copy(leadMs = (tuning.leadMs - 10).coerceIn(TrackingTuning.MIN_LEAD_MS, TrackingTuning.MAX_LEAD_MS)))
                    },
                    onPlus = {
                        onTuning(tuning.copy(leadMs = (tuning.leadMs + 10).coerceIn(TrackingTuning.MIN_LEAD_MS, TrackingTuning.MAX_LEAD_MS)))
                    },
                )
                Stepper("Omega", f(tuning.smootherOmega),
                    onMinus = {
                        onTuning(tuning.copy(smootherOmega = (tuning.smootherOmega - 5f).coerceIn(TrackingTuning.MIN_OMEGA, TrackingTuning.MAX_OMEGA)))
                    },
                    onPlus = {
                        onTuning(tuning.copy(smootherOmega = (tuning.smootherOmega + 5f).coerceIn(TrackingTuning.MIN_OMEGA, TrackingTuning.MAX_OMEGA)))
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Analysis height", style = Mono, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val heights = TrackingTuning.ANALYSIS_HEIGHTS
                        val next = heights[(heights.indexOf(tuning.analysisHeight) + 1).mod(heights.size)]
                        onTuning(tuning.copy(analysisHeight = next))
                    }) { Text("${tuning.analysisHeight}p >", style = Mono.copy(color = AccentColor)) }
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onCopyReport) { Text("Copy report", style = Mono.copy(color = AccentColor)) }
                    TextButton(onClick = { onTuning(tuning.copy(debugEnabled = false)) }) {
                        Text("Hide", style = Mono.copy(color = AccentColor))
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title.uppercase(), style = Mono.copy(color = DimColor), modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = Mono.copy(color = DimColor), modifier = Modifier.weight(1f))
        Text(value, style = Mono)
    }
}

@Composable
private fun SmallChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = Mono.copy(color = Color.Unspecified)) },
    )
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Mono, modifier = Modifier.weight(1f))
        TextButton(onClick = onMinus) { Text("-", style = Mono.copy(color = AccentColor, fontSize = 14.sp)) }
        Text(value, style = Mono, modifier = Modifier.widthIn(min = 36.dp))
        TextButton(onClick = onPlus) { Text("+", style = Mono.copy(color = AccentColor, fontSize = 14.sp)) }
    }
}

@Composable
private fun Sparkline(label: String, values: List<Float>) {
    val finite = values.filter { it.isFinite() }
    val min = finite.minOrNull() ?: 0f
    val max = finite.maxOrNull() ?: 0f
    val line = AccentColor
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = Mono.copy(color = DimColor), modifier = Modifier.weight(1f))
            Text("${DebugReport.f1(min)} .. ${DebugReport.f1(max)}", style = Mono)
        }
        Box(Modifier.fillMaxWidth().height(24.dp)) {
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                if (finite.size < 2) return@Canvas
                val range = (max - min).let { if (it < 1e-6f) 1f else it }
                val stepX = size.width / (finite.size - 1)
                val path = Path()
                finite.forEachIndexed { i, v ->
                    val x = i * stepX
                    val y = size.height - ((v - min) / range) * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, line, style = Stroke(width = 1.2.dp.toPx()))
            }
        }
    }
}
