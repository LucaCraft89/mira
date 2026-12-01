// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.motion.VelocityEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsAndVelocityTest {
    @Test fun fpsAndAveragesOverTheWindow() {
        val c = StatsCollector(windowMs = 2000)
        // 31 frames, 33.33 ms apart => ~30 fps over 1 s.
        for (i in 0..30) c.onAnalysis(i * 1000L / 30, 10f + (i % 2), 2f, 3f, true, 20, 0.8f, 40f)
        val s = c.snapshot(1000, DebugStats())
        assertEquals(30f, s.analysisFps, 0.5f)
        assertEquals(10.5f, s.analysisMsAvg, 0.2f)
        assertEquals(11f, s.analysisMsMax, 1e-3f)
        assertEquals(100f, s.motionOkPercent, 1e-3f)
        assertEquals(20f, s.motionInliersAvg, 1e-3f)
        assertTrue(s.frameAgeKnown)
        assertEquals(40f, s.frameAgeMsAvg, 1e-3f)
    }

    @Test fun oldSamplesFallOutOfTheWindow() {
        val c = StatsCollector(windowMs = 1000)
        c.onAnalysis(0, 50f, 0f, 0f, false, 0, 0f, null)
        c.onAnalysis(5000, 10f, 0f, 0f, true, 5, 0.5f, null)
        val s = c.snapshot(5000, DebugStats())
        assertEquals(10f, s.analysisMsAvg, 1e-3f)
        assertEquals(100f, s.motionOkPercent, 1e-3f)
        assertFalse(s.frameAgeKnown)
    }

    @Test fun motionFailuresLowerTheOkPercent() {
        val c = StatsCollector()
        repeat(4) { c.onAnalysis(it * 33L, 5f, 1f, 1f, it % 2 == 0, 10, 0.5f, null) }
        assertEquals(50f, c.snapshot(100, DebugStats()).motionOkPercent, 1e-3f)
    }

    @Test fun decodeStatsAndLatency() {
        val c = StatsCollector()
        c.onDecode(0, 40f, 90f); c.onDecode(100, 60f, 110f)
        val s = c.snapshot(150, DebugStats())
        assertEquals(50f, s.decodeMsAvg, 1e-3f)
        assertEquals(60f, s.decodeMsMax, 1e-3f)
        assertEquals(100f, s.decodeLatencyMsAvg, 1e-3f)
    }

    @Test fun historyIsBoundedAndKeepsDescriptiveFields() {
        val c = StatsCollector(historySize = 5)
        var s = DebugStats(analysisResolution = "1920x1080", decodePath = "A8 luma")
        repeat(20) { c.onAnalysis(it * 33L, 5f, 1f, 1f, true, 10, 0.5f, null); s = c.snapshot(it * 33L, s) }
        assertEquals(5, s.history.fps.size)
        assertEquals("1920x1080", s.analysisResolution)
        assertEquals("A8 luma", s.decodePath)
    }

    @Test fun emptyCollectorProducesZerosNotNaN() {
        val s = StatsCollector().snapshot(1000, DebugStats())
        assertEquals(0f, s.analysisFps); assertEquals(0f, s.analysisMsAvg); assertEquals(0f, s.motionOkPercent)
        assertFalse(s.analysisMsAvg.isNaN())
    }

    @Test fun velocityConvergesOnSteadyMotion() {
        val v = VelocityEstimator()
        repeat(10) { v.onShift(10f, -5f, 33.3f) } // 300 px/s, -150 px/s
        assertEquals(300f, v.vx, 3f)
        assertEquals(-150f, v.vy, 3f)
    }

    @Test fun failuresDecayVelocityToZero() {
        val v = VelocityEstimator()
        repeat(10) { v.onShift(10f, 0f, 33.3f) }
        repeat(30) { v.onFailure() }
        assertEquals(0f, v.vx); assertEquals(0f, v.vy)
    }

    @Test fun discontinuitiesAndGlitchesAreIgnored() {
        val v = VelocityEstimator()
        v.onShift(10f, 0f, 1000f)   // frame gap far too long
        v.onShift(5000f, 0f, 33f)   // absurd speed
        v.onShift(10f, 0f, 0f)      // zero dt
        assertEquals(0f, v.vx)
    }

    @Test fun resyncErrorIsAveragedOverTheWindow() {
        val c = StatsCollector(windowMs = 1000)
        c.onResync(0, 2f); c.onResync(100, 6f)
        val s = c.snapshot(150, DebugStats())
        assertEquals(4f, s.resyncErrorPxAvg, 1e-3f)
        assertEquals(6f, s.resyncErrorPxMax, 1e-3f)
        assertEquals(0f, c.snapshot(5000, DebugStats()).resyncErrorPxAvg, 0f)
    }
}
