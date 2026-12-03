// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.track.MotionSource
import io.github.lucacraft89.mira.core.scanner.track.VisionMiss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsCollectorTest {
    @Test fun fpsTimingsAndMotionSourcesOverTheWindow() {
        val s = StatsCollector()
        for (i in 0 until 31) {
            val src = when { i % 10 == 0 -> MotionSource.Gyro; i % 10 == 5 -> MotionSource.Coast; else -> MotionSource.Vision }
            s.onAnalysis(1000L + i * 33, 10f, 2f, 4f, src, 40, 0.9f, 80f)
        }
        val d = s.snapshot(2000, DebugStats(phase = "Tracking"))
        assertEquals(30.3f, d.analysisFps, 0.1f)
        assertEquals(10f, d.analysisMsAvg, 1e-4f); assertEquals(2f, d.prepMsAvg, 1e-4f); assertEquals(4f, d.motionMsAvg, 1e-4f)
        assertEquals(100f * 4 / 31, d.gyroPercent, 0.01f)
        assertEquals(100f * 3 / 31, d.coastPercent, 0.01f)
        assertEquals(40f, d.inliersAvg, 0f)
        assertTrue(d.frameAgeKnown); assertEquals(80f, d.frameAgeMsAvg, 0f)
        assertEquals("Tracking", d.phase)
    }

    @Test fun visionMissReasonsArePercentOfTrackedFrames() {
        val s = StatsCollector()
        val misses = listOf(VisionMiss.None, VisionMiss.None, VisionMiss.FewPoints, VisionMiss.NoConsensus, VisionMiss.LowConfidence)
        for ((i, m) in misses.withIndex()) {
            val src = if (m == VisionMiss.None) MotionSource.Vision else MotionSource.Coast
            s.onAnalysis(1000L + i * 33, 5f, 1f, 1f, src, 20, 0.8f, null, points = 30, miss = m)
        }
        s.onAnalysis(1200, 5f, 1f, 1f, null, 0, 0f, null) // tracking off: not counted
        val d = s.snapshot(1300, DebugStats())
        assertEquals(20f, d.missFewPointsPercent, 1e-4f)
        assertEquals(20f, d.missNoConsensusPercent, 1e-4f)
        assertEquals(20f, d.missLowConfidencePercent, 1e-4f)
        assertEquals(30f, d.pointsAvg, 1e-4f)
    }

    @Test fun decodesResyncAndPreviewOffsets() {
        val s = StatsCollector()
        s.onDecode(1000, 40f, 120f); s.onDecode(1500, 60f, 140f)
        s.onResync(1000, 2f); s.onResync(1200, 6f); s.onResync(1300, 3f)
        s.onResync(1300, 80f, linear = true)
        s.onPreview(1000, -10f); s.onPreview(1100, 10f); s.onPreview(1200, 3f)
        val d = s.snapshot(1600, DebugStats())
        assertEquals(50f, d.decodeMsAvg, 0f); assertEquals(60f, d.decodeMsMax, 0f); assertEquals(130f, d.decodeLatencyMsAvg, 0f)
        assertEquals(11f / 3, d.resyncErrorPxAvg, 1e-4f); assertEquals(6f, d.resyncErrorPxMax, 0f)
        assertEquals(3f, d.resyncErrorPxMedian, 0f); assertEquals(3, d.resyncCount)
        // A 1D barcode's wandering scan line must not pollute the 2D drift numbers.
        assertEquals(80f, d.linearResyncPxAvg, 0f); assertEquals(1, d.linearResyncCount)
        assertTrue(d.previewOffsetKnown); assertEquals(1f, d.previewOffsetMsAvg, 1e-4f)
    }

    @Test fun oldSamplesFallOutAndEmptyIsZeroNotNaN() {
        val s = StatsCollector(windowMs = 1000)
        s.onAnalysis(0, 10f, 1f, 1f, MotionSource.Vision, 10, 0.5f, null)
        s.onDecode(0, 50f, null)
        val d = s.snapshot(5000, DebugStats())
        assertEquals(0f, d.analysisFps, 0f); assertEquals(0f, d.decodeMsAvg, 0f); assertEquals(0f, d.visionPercent, 0f)
        assertFalse(d.frameAgeKnown); assertFalse(d.previewOffsetKnown)
        assertTrue(listOf(d.analysisMsAvg, d.resyncErrorPxAvg, d.decodesPerSecond).all { it.isFinite() })
    }

    @Test fun historyIsBounded() {
        val s = StatsCollector(historySize = 5)
        repeat(12) { s.snapshot(it * 100L, DebugStats()) }
        assertEquals(5, s.snapshot(2000, DebugStats()).history.fps.size)
    }
}
