// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LagSearchCalibratorTest {
    /** A smooth hand-tremor-like signal (rad/s scale irrelevant): sum of incommensurate sines, time in ms. */
    private fun signal(tMs: Double) = 8.0 * sin(2 * PI * 3.1 * tMs / 1000) + 5.0 * sin(2 * PI * 7.3 * tMs / 1000 + 1) + 3.0 * sin(2 * PI * 11.7 * tMs / 1000 + 2)
    private fun signalY(tMs: Double) = 7.0 * sin(2 * PI * 2.3 * tMs / 1000 + 0.5) + 4.0 * sin(2 * PI * 8.9 * tMs / 1000)

    /** Per-frame shift = signal change over one 33 ms frame, as seen by a camera whose true timing is `trueLagMs` off. */
    private fun run(trueLagMs: Int, gain: Float, frames: Int = 120, sign: Float = 1f): LagSearchCalibrator {
        val c = LagSearchCalibrator()
        for (i in 1..frames) {
            val t = i * 33.3
            fun shift(f: (Double) -> Double, offsetMs: Double) = (f(t + offsetMs) - f(t - 33.3 + offsetMs)).toFloat()
            // Vision sees the motion at the camera's timestamps; the gyro readings that match it are `trueLagMs` later.
            val mx = gain * sign * shift(::signal, trueLagMs.toDouble())
            val my = gain * sign * shift(::signalY, trueLagMs.toDouble())
            c.update({ off -> Triple(shift(::signal, off.toDouble()), shift(::signalY, off.toDouble()), 0f) }, mx, my, 0f)
        }
        return c
    }

    @Test fun findsTheGyroToCameraTimeOffset() {
        for (lag in listOf(0, 20, 40, 70)) {
            val c = run(lag, 1f)
            assertEquals("lag $lag", lag.toFloat(), c.bestOffsetMs.toFloat(), 10f)
            assertEquals(InertialState.Active, c.state)
            assertEquals(1f, c.gains.x, 0.1f)
        }
    }

    @Test fun learnsGainAndSignTogetherWithTheOffset() {
        val c = run(trueLagMs = 40, gain = 1.3f, sign = -1f)
        assertEquals(40f, c.bestOffsetMs.toFloat(), 10f)
        assertEquals(InertialState.Active, c.state)
        assertEquals(-1.3f, c.gains.x, 0.15f)
        assertEquals(-1.3f, c.gains.y, 0.15f)
        assertTrue(c.corrX < -0.9f)
    }

    @Test fun withNoUsableSignalItKeepsTheDefaultOffsetAndStaysCalibrating() {
        val c = LagSearchCalibrator()
        repeat(50) { c.update({ null }, 0f, 0f, 0f) }
        assertEquals(20, c.bestOffsetMs)
        assertEquals(InertialState.Calibrating, c.state)
    }

    @Test fun resetReturnsToTheDefault() {
        val c = run(70, 1f)
        c.reset()
        assertEquals(20, c.bestOffsetMs)
        assertEquals(InertialState.Calibrating, c.state)
    }
}
