// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class GyroMotionModelTest {
    private val frameNs = 33_333_333L

    /** Image-motion rate (normalised x, y, roll per s) of a wobbly hand at time t. */
    private fun rate(t: Double) = doubleArrayOf(
        0.9 * cos(2 * PI * 0.7 * t) + 0.3 * sin(2 * PI * 1.9 * t),
        0.6 * sin(2 * PI * 0.5 * t + 1) + 0.2 * cos(2 * PI * 2.3 * t),
        0.3 * sin(2 * PI * 0.9 * t),
    )

    /**
     * Fills a gyro buffer with ω = mapping^-1-ish samples: ω = [toGyro] · rate(t - lag), and runs [frames] frames of
     * observations (vision = exact image motion over each frame interval).
     */
    private fun run(
        model: GyroMotionModel, toGyro: DoubleArray, lagSec: Double, frames: Int = 90,
        gyroNoise: Double = 0.005, scramble: Boolean = false,
    ): GyroBuffer {
        val buf = GyroBuffer()
        val r = Random(3)
        val dt = 1.0 / 400
        var t = 0.0
        val end = frames / 30.0 + 0.2
        while (t < end) {
            val m = rate(if (scramble) r.nextDouble() * 100 else t - lagSec)
            val w = DoubleArray(3) { i -> toGyro[i * 3] * m[0] + toGyro[i * 3 + 1] * m[1] + toGyro[i * 3 + 2] * m[2] + r.nextDouble(-gyroNoise, gyroNoise) }
            buf.add((t * 1e9).toLong(), w[0].toFloat(), w[1].toFloat(), w[2].toFloat())
            t += dt
        }
        for (k in 1..frames) {
            val a = (k - 1) * frameNs
            val b = k * frameNs
            model.observe(buf, a, b, integrateRate(a / 1e9, b / 1e9))
        }
        return buf
    }

    private fun integrateRate(a: Double, b: Double): DoubleArray {
        val out = DoubleArray(3)
        val n = 50
        for (i in 0 until n) {
            val r = rate(a + (b - a) * (i + 0.5) / n)
            for (k in 0 until 3) out[k] += r[k] * (b - a) / n
        }
        return out
    }

    private fun assertPredicts(model: GyroMotionModel, buf: GyroBuffer, k: Int) {
        val p = model.predict(buf, (k - 1) * frameNs, k * frameNs)!!
        val want = integrateRate((k - 1) * frameNs / 1e9, k * frameNs / 1e9)
        for (i in 0 until 3) assertEquals("axis $i", want[i], p[i], 0.03 * (kotlin.math.abs(want[i]) + 0.01))
    }

    @Test fun learnsAnUnknownAxisSwapSignsAndScaleAndTheLag() {
        val model = GyroMotionModel()
        // Portrait-like: image x <- device -y, image y <- device -x, roll <- -z, with a focal-length-like scale.
        val toGyro = doubleArrayOf(0.0, -1.7, 0.0, -1.7, 0.0, 0.0, 0.0, 0.0, -1.0)
        val buf = run(model, toGyro, lagSec = 0.03)
        assertTrue(model.trusted)
        assertEquals(30, model.lagMs)
        assertTrue(model.r2x > 0.95f && model.r2y > 0.95f)
        assertPredicts(model, buf, 85)
    }

    @Test fun aMirroredFrontCameraIsJustAnotherMatrix() {
        val model = GyroMotionModel()
        val buf = run(model, doubleArrayOf(1.4, 0.0, 0.0, 0.0, -1.4, 0.0, 0.0, 0.0, 1.0), lagSec = -0.01)
        assertTrue(model.trusted)
        assertEquals(-10, model.lagMs)
        assertPredicts(model, buf, 80)
    }

    @Test fun aGyroUnrelatedToTheImageIsNeverTrusted() {
        val model = GyroMotionModel()
        val buf = run(model, doubleArrayOf(0.0, -1.7, 0.0, -1.7, 0.0, 0.0, 0.0, 0.0, -1.0), lagSec = 0.0, scramble = true)
        assertFalse(model.trusted)
        assertNull(model.predict(buf, 0, frameNs))
    }

    @Test fun resetForgetsEverything() {
        val model = GyroMotionModel()
        run(model, doubleArrayOf(0.0, -1.7, 0.0, -1.7, 0.0, 0.0, 0.0, 0.0, -1.0), lagSec = 0.0)
        assertTrue(model.trusted)
        model.reset()
        assertFalse(model.trusted)
        assertEquals(0, model.lagMs)
    }

    @Test fun aStillPhoneTeachesNothing() {
        val model = GyroMotionModel()
        val buf = GyroBuffer()
        for (i in 0..2000) buf.add(i * 2_500_000L, 0.0001f, -0.0001f, 0f)
        for (k in 1..60) model.observe(buf, (k - 1) * frameNs, k * frameNs, doubleArrayOf(0.0, 0.0, 0.0))
        assertFalse(model.trusted)
        assertEquals(0f, model.samples, 0f)
    }
}
