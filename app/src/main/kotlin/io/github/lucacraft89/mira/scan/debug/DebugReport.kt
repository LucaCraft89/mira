// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan.debug

import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import java.util.Locale

data class DeviceInfo(val model: String, val androidApi: Int, val appVersion: String)

/** min / max / average of a sample series; [count] == 0 means no data. */
data class SeriesStats(val count: Int, val min: Float, val max: Float, val avg: Float) {
    companion object {
        fun of(values: List<Float>): SeriesStats {
            val v = values.filter { it.isFinite() }
            if (v.isEmpty()) return SeriesStats(0, 0f, 0f, 0f)
            return SeriesStats(v.size, v.min(), v.max(), (v.sumOf { it.toDouble() } / v.size).toFloat())
        }
    }
}

/** Plain-text, paste-friendly snapshot of the debug state. Pure Kotlin so it can be unit tested. */
object DebugReport {
    /** One decimal, never NaN/Infinity ("n/a" instead). */
    fun f1(v: Float): String = if (v.isFinite()) String.format(Locale.ROOT, "%.1f", v) else "n/a"

    /** Two decimals, never NaN/Infinity ("n/a" instead). */
    fun f2(v: Float): String = if (v.isFinite()) String.format(Locale.ROOT, "%.2f", v) else "n/a"

    fun build(stats: DebugStats, tuning: TrackingTuning, device: DeviceInfo): String = buildString {
        fun line(s: String) = append(s).append('\n')
        fun kv(k: String, v: String) = line("  ${k.padEnd(22)}$v")
        fun series(name: String, unit: String, values: List<Float>) {
            val s = SeriesStats.of(values)
            if (s.count == 0) {
                kv(name, "no data")
            } else {
                kv(name, "min ${f1(s.min)} / max ${f1(s.max)} / avg ${f1(s.avg)} $unit (n=${s.count})")
            }
        }

        line("Mira tracking debug report")
        line("[device]")
        kv("model", device.model)
        kv("android api", device.androidApi.toString())
        kv("app version", device.appVersion)
        line("[tuning]")
        kv("motion tracking", tuning.motionTracking.toString())
        kv("prediction", tuning.prediction.toString())
        kv("lead", "${tuning.leadMs} ms")
        kv("smoother omega", f1(tuning.smootherOmega))
        kv("analysis height", "${tuning.analysisHeight} px")
        kv("inertial", tuning.inertial.toString())
        kv("in-frame outline", tuning.frameOverlay.toString())
        kv("target fps", tuning.targetFps.toString())
        line("[pipeline]")
        kv("analysis fps", f1(stats.analysisFps))
        kv("analysis", "avg ${f1(stats.analysisMsAvg)} ms / max ${f1(stats.analysisMsMax)} ms")
        kv("prep (copy+scale)", "${f1(stats.prepMsAvg)} ms")
        kv("tracking", "${f1(stats.motionMsAvg)} ms")
        kv("moved by", "vision ${f1(stats.visionPercent)} % / gyro ${f1(stats.gyroPercent)} % / coast ${f1(stats.coastPercent)} %")
        kv("vision misses", "few points ${f1(stats.missFewPointsPercent)} % / no consensus ${f1(stats.missNoConsensusPercent)} % / weak ${f1(stats.missLowConfidencePercent)} %")
        kv("points tracked", f1(stats.pointsAvg))
        kv("inliers", f1(stats.inliersAvg))
        kv("confidence", f2(stats.confidenceAvg))
        kv("own-motion codes", stats.independentCodes.toString())
        kv("fps range", stats.fpsRange)
        kv("re-sync error", "avg ${f1(stats.resyncErrorPxAvg)} px / max ${f1(stats.resyncErrorPxMax)} px")
        kv("re-sync median", "${f1(stats.resyncErrorPxMedian)} px (n=${stats.resyncCount})")
        kv("re-sync 1D codes", "avg ${f1(stats.linearResyncPxAvg)} px (n=${stats.linearResyncCount})")
        line("[decode]")
        kv("decode", "avg ${f1(stats.decodeMsAvg)} ms / max ${f1(stats.decodeMsMax)} ms")
        kv("decodes per second", f1(stats.decodesPerSecond))
        kv("path", stats.decodePath)
        kv("capture->result", "${f1(stats.decodeLatencyMsAvg)} ms")
        line("[latency]")
        kv("frame age", "${f1(stats.frameAgeMsAvg)} ms (${if (stats.frameAgeKnown) "known" else "unknown"})")
        kv("preview vs analysis", if (stats.previewOffsetKnown) "${f1(stats.previewOffsetMsAvg)} ms" else "n/a (no in-frame outline)")
        kv("applied lead", "${f1(stats.appliedLeadMs)} ms")
        kv("camera velocity", "vx ${f1(stats.velocityX)} / vy ${f1(stats.velocityY)} px/s")
        kv("gyro", stats.gyroState)
        kv("gyro rate", "${f1(stats.gyroHz)} Hz")
        kv("gyro lag", "${f1(stats.gyroLagMs)} ms (learned offset)")
        kv("gyro fit R²", "x ${f2(stats.gyroR2X)} / y ${f2(stats.gyroR2Y)}")
        line("[geometry]")
        kv("analysis resolution", stats.analysisResolution)
        kv("tracking resolution", stats.trackingResolution)
        kv("crop/rotation", stats.cropAndRotation)
        kv("view size", stats.viewSize)
        kv("zoom", "${f1(stats.zoomRatio)}x")
        kv("last auto-zoom", stats.lastAutoZoom)
        kv("tracked codes", stats.trackedCodes.toString())
        kv("phase", stats.phase)
        line("[history]")
        series("fps", "fps", stats.history.fps)
        series("analysis ms", "ms", stats.history.analysisMs)
        series("decode ms", "ms", stats.history.decodeMs)
        series("frame age ms", "ms", stats.history.frameAgeMs)
    }.trimEnd()
}
