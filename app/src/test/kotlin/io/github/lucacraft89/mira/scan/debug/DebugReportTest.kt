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

    @Test fun includesTrackingGyroAndLatencyStats() {
        val stats = DebugStats(
            gyroState = "active", gyroR2X = 0.98f, gyroR2Y = 0.934f, gyroHz = 200f, gyroLagMs = 20f,
            visionPercent = 90f, gyroPercent = 8f, coastPercent = 2f, independentCodes = 1,
            previewOffsetMsAvg = -4.5f, previewOffsetKnown = true, trackingResolution = "288x640 (1/2)",
            resyncErrorPxAvg = 6.5f, resyncErrorPxMax = 18f, fpsRange = "60-60",
        )
        val text = DebugReport.build(stats, TrackingTuning(inertial = false, targetFps = 60), device)
        assertTrue(text.contains("inertial              false"))
        assertTrue(text.contains("target fps"))
        assertTrue(text.contains("gyro                  active"))
        assertTrue(text.contains("x 0.98 / y 0.93"))
        assertTrue(text.contains("20.0 ms (learned offset)"))
        assertTrue(text.contains("200.0 Hz"))
        assertTrue(text.contains("vision 90.0 % / gyro 8.0 % / coast 2.0 %"))
        assertTrue(text.contains("-4.5 ms"))
        assertTrue(text.contains("288x640 (1/2)"))
        assertTrue(text.contains("avg 6.5 px / max 18.0 px"))
        assertTrue(text.contains("60-60"))
    }

    @Test fun visionMissesAndResyncSplitAreReported() {
        val stats = DebugStats(
            missFewPointsPercent = 20f, missNoConsensusPercent = 5f, missLowConfidencePercent = 1f, pointsAvg = 31f,
            resyncErrorPxMedian = 2.5f, resyncCount = 12, linearResyncPxAvg = 40f, linearResyncCount = 3,
        )
        val text = DebugReport.build(stats, TrackingTuning(), device)
        assertTrue(text.contains("few points 20.0 % / no consensus 5.0 % / weak 1.0 %"))
        assertTrue(text.contains("31.0"))
        assertTrue(text.contains("2.5 px (n=12)"))
        assertTrue(text.contains("avg 40.0 px (n=3)"))
    }

    @Test fun previewOffsetIsMarkedUnknownWithoutTheInFrameOutline() {
        assertTrue(DebugReport.build(DebugStats(), TrackingTuning(), device).contains("n/a (no in-frame outline)"))
    }

    @Test fun newStatsAreNanSafe() {
        val nan = Float.NaN
        val text = DebugReport.build(
            DebugStats(gyroR2X = nan, gyroR2Y = Float.POSITIVE_INFINITY, gyroLagMs = nan, gyroHz = nan,
                previewOffsetMsAvg = nan, previewOffsetKnown = true, resyncErrorPxAvg = nan, resyncErrorPxMax = Float.NEGATIVE_INFINITY),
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
