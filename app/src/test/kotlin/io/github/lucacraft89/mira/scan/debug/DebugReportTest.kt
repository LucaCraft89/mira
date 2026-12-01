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

    @Test fun formatIsLocaleIndependent() {
        assertEquals("1.5", DebugReport.f1(1.5f))
        assertEquals("n/a", DebugReport.f1(Float.NaN))
    }
}
