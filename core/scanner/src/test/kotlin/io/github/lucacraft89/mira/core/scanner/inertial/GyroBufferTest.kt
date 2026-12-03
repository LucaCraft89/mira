// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GyroBufferTest {
    private fun constantRate(wx: Float, wy: Float, wz: Float, fromNs: Long = 0, toNs: Long = 1_000_000_000, stepNs: Long = 5_000_000): GyroBuffer {
        val b = GyroBuffer()
        var t = fromNs
        while (t <= toNs) { b.add(t, wx, wy, wz); t += stepNs }
        return b
    }

    @Test fun integratesConstantRate() {
        val b = constantRate(1f, -2f, 0.5f)
        val r = b.integrate(200_000_000, 500_000_000)!! // 0.3 s
        assertEquals(0.3, r[0], 1e-6); assertEquals(-0.6, r[1], 1e-6); assertEquals(0.15, r[2], 1e-6)
    }

    @Test fun reverseIntervalNegates() {
        val b = constantRate(1f, 0f, 0f)
        assertEquals(-0.1, b.integrate(300_000_000, 200_000_000)!![0], 1e-6)
    }

    @Test fun interpolatesBetweenSamplesAndRamps() {
        val b = GyroBuffer()
        // omega ramps 0 -> 2 rad/s over 1 s: angle(t) = t^2, so over [0.2, 0.6] = 0.36 - 0.04 = 0.32
        for (i in 0..100) b.add(i * 10_000_000L, 0f, 2f * i / 100f, 0f)
        assertEquals(0.32, b.integrate(200_000_000, 600_000_000)!![1], 1e-4)
        // off-grid end points
        assertEquals(0.32, b.integrate(200_000_000, 600_000_000)!![1], 1e-4)
        assertEquals(0.5625 - 0.0225, b.integrate(150_000_000, 750_000_000)!![1], 1e-4)
    }

    @Test fun holdsLastRateBrieflyThenGivesUp() {
        val b = constantRate(1f, 0f, 0f, toNs = 1_000_000_000)
        assertEquals(0.03, b.integrate(980_000_000, 1_030_000_000)!![0] - 0.02 + 0.0, 1e-4) // 0.02 s inside + 0.03 s held
        assertNull(b.integrate(900_000_000, 1_100_000_000)) // 100 ms past the newest sample
    }

    @Test fun refusesIntervalsBeforeTheOldestSampleAndTinyBuffers() {
        val b = constantRate(1f, 0f, 0f, fromNs = 500_000_000, toNs = 1_000_000_000)
        assertNull(b.integrate(100_000_000, 600_000_000))
        assertNull(GyroBuffer().integrate(0, 10))
        assertEquals(0.0, constantRate(1f, 1f, 1f).integrate(300, 300)!![0], 0.0)
    }

    @Test fun ringBufferWrapsAndKeepsIntegrating() {
        val b = GyroBuffer(capacity = 50)
        var t = 0L
        repeat(500) { b.add(t, 1f, 0f, 0f); t += 5_000_000 }
        assertEquals(50, b.sampleCount())
        assertEquals(0.1, b.integrate(t - 5_000_000 - 100_000_000, t - 5_000_000)!![0], 1e-6)
        assertEquals(200f, b.rateHz(), 1f)
    }
}
