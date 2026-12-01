// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan.debug

import io.github.lucacraft89.mira.core.scanner.debug.DebugStats
import io.github.lucacraft89.mira.core.scanner.debug.StatsHistory
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugReportTest {
    private val device = DeviceInfo("Pixel 9", 35, "1.2.3")

    @Test fun includesDeviceTuningAndStats() {
        val stats = DebugStats(analysisFps = 29.96f, decodePath = "A8 luma", trackedCodes = 2, phase = "Tracking")
        val text = DebugReport.build(stats, TrackingTuning(leadMs = 50, analysisHeight = 720), device)
        assertTrue(text.contains("Pixel 9"))
        assertTrue(text.contains("35"))
        assertTrue(text.contains("1.2.3"))
        assertTrue(text.contains("50 ms"))
        assertTrue(text.contains("720 px"))
        assertTrue(text.contains("30.0"))
        assertTrue(text.contains("A8 luma"))
        assertTrue(text.contains("Tracking"))
        assertTrue(text.lines().size > 20)
    }

    @Test fun historyStats() {
        val s = SeriesStats.of(listOf(1f, 2f, 6f))
        assertEquals(3, s.count)
        assertEquals(1f, s.min, 0f)
        assertEquals(6f, s.max, 0f)
        assertEquals(3f, s.avg, 1e-6f)
        val text = DebugReport.build(
            DebugStats(history = StatsHistory(fps = listOf(1f, 2f, 6f))), TrackingTuning(), device,
        )
        assertTrue(text.contains("min 1.0 / max 6.0 / avg 3.0 fps (n=3)"))
    }

    @Test fun emptySeries() {
        val s = SeriesStats.of(emptyList())
        assertEquals(0, s.count)
        val text = DebugReport.build(DebugStats(), TrackingTuning(), device)
        assertTrue(text.contains("no data"))
    }

    @Test fun neverPrintsNanOrInfinity() {
        val stats = DebugStats(
            analysisFps = Float.NaN,
            analysisMsAvg = Float.POSITIVE_INFINITY,
            velocityX = Float.NEGATIVE_INFINITY,
            history = StatsHistory(fps = listOf(Float.NaN, 2f, Float.POSITIVE_INFINITY)),
        )
        val text = DebugReport.build(stats, TrackingTuning(smootherOmega = Float.NaN), device)
        assertFalse(text.contains("NaN"))
        assertFalse(text.contains("Infinity"))
        assertTrue(text.contains("n/a"))
        assertEquals(1, SeriesStats.of(stats.history.fps).count)
    }

    @Test fun includesInertialTuningAndStats() {
        val stats = DebugStats(
            inertialState = "active", gyroGainX = 0.98f, gyroGainY = 1.034f, gyroGainRoll = 1f, gyroHz = 200f,
            focalPx = 1450f, focalSource = "intrinsics", resyncErrorPxAvg = 6.5f, resyncErrorPxMax = 18f,
            fpsRange = "60-60",
        )
        val text = DebugReport.build(stats, TrackingTuning(inertial = false, displayLatencyMs = 80, targetFps = 60), device)
        assertTrue(text.contains("inertial              false"))
        assertTrue(text.contains("80 ms"))
        assertTrue(text.contains("target fps"))
        assertTrue(text.contains("active"))
        assertTrue(text.contains("x 0.98 / y 1.03 / roll 1.00"))
        assertTrue(text.contains("200.0 Hz"))
        assertTrue(text.contains("1450.0 px (intrinsics)"))
        assertTrue(text.contains("avg 6.5 px / max 18.0 px"))
        assertTrue(text.contains("60-60"))
    }

    @Test fun newStatsAreNanSafe() {
        val nan = Float.NaN
        val text = DebugReport.build(
            DebugStats(gyroGainX = nan, gyroGainY = Float.POSITIVE_INFINITY, gyroGainRoll = nan, gyroHz = nan,
                focalPx = nan, resyncErrorPxAvg = nan, resyncErrorPxMax = Float.NEGATIVE_INFINITY),
            TrackingTuning(), device,
        )
        assertFalse(text.contains("NaN"))
        assertFalse(text.contains("Infinity"))
        assertEquals("n/a", DebugReport.f2(nan))
        assertEquals("1.50", DebugReport.f2(1.5f))
    }

    @Test fun formatIsLocaleIndependent() {
        assertEquals("1.5", DebugReport.f1(1.5f))
        assertEquals("n/a", DebugReport.f1(Float.NaN))
    }
}
