// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.tan

class InertialTest {
    private val intr = Intrinsics(focalPx = 1000f, cx = 500f, cy = 1000f)
    private val centre = listOf(Point(500f, 1000f))

    // ---- GyroBuffer ---------------------------------------------------------------------------------------------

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

    // ---- axis mapping + projection --------------------------------------------------------------------------------

    @Test fun panningTheCameraLeftMovesTheSceneRight() {
        // Device yaw about its own +y (up) axis, portrait: camera turns left, scene slides right in the image.
        val cam = AxisMapping.deviceToCamera(doubleArrayOf(0.0, 0.05, 0.0), 0)
        val moved = InertialModel.rotateScene(centre, cam, intr)!!.first()
        assertEquals(1000.0 * tan(0.05), (moved.x - 500f).toDouble(), 0.01)
        assertEquals(0f, moved.y - 1000f, 1e-3f)
    }

    @Test fun tiltingTheCameraUpMovesTheSceneDown() {
        // Rotation about device +x (right-hand rule) swings the top edge towards the user, so the back camera
        // looks up and the scene slides down the image.
        val cam = AxisMapping.deviceToCamera(doubleArrayOf(0.05, 0.0, 0.0), 0)
        val moved = InertialModel.rotateScene(centre, cam, intr)!!.first()
        assertEquals(1000.0 * tan(0.05), (moved.y - 1000f).toDouble(), 0.01)
        assertEquals(0f, moved.x - 500f, 1e-3f)
    }

    @Test fun landscapeMappingGivesTheSameVisualResultForTheSamePhysicalMotion() {
        // Landscape-left: world-up is device +x. Yawing left = +x rotation => scene moves right, like portrait yaw.
        val cam = AxisMapping.deviceToCamera(doubleArrayOf(0.05, 0.0, 0.0), 1)
        val moved = InertialModel.rotateScene(centre, cam, intr)!!.first()
        assertTrue(moved.x - 500f > 40f)
        assertEquals(0f, moved.y - 1000f, 1e-3f)
        // Landscape-right (rotation 3): world-up is device -x, so yawing left = -x rotation.
        val cam3 = AxisMapping.deviceToCamera(doubleArrayOf(-0.05, 0.0, 0.0), 3)
        assertTrue(InertialModel.rotateScene(centre, cam3, intr)!!.first().x - 500f > 40f)
        // Upside-down portrait (2): world-up is device -y.
        val cam2 = AxisMapping.deviceToCamera(doubleArrayOf(0.0, -0.05, 0.0), 2)
        assertTrue(InertialModel.rotateScene(centre, cam2, intr)!!.first().x - 500f > 40f)
    }

    @Test fun rollRotatesTheSceneTheOtherWay() {
        val cam = doubleArrayOf(0.0, 0.0, 0.1) // camera rolls clockwise (x -> y)
        val moved = InertialModel.rotateScene(listOf(Point(600f, 1000f)), cam, intr)!!.first()
        assertTrue(moved.y < 1000f) // scene turns counter-clockwise: the point on the right goes up
        assertEquals(100.0 * Math.cos(0.1), (moved.x - 500f).toDouble(), 1e-3)
    }

    @Test fun gainsScaleAndFlipTheRotation() {
        val cam = doubleArrayOf(0.0, 0.05, 0.0)
        val base = InertialModel.rotateScene(centre, cam, intr)!!.first().x - 500f
        val flipped = InertialModel.rotateScene(centre, cam, intr, RotationGains(y = -1f))!!.first().x - 500f
        val half = InertialModel.rotateScene(centre, cam, intr, RotationGains(y = 0.5f))!!.first().x - 500f
        assertEquals(-base, flipped, 0.01f)
        assertEquals(-1000f * tan(0.025f), half, 0.01f)
        assertEquals(centre, InertialModel.rotateScene(centre, doubleArrayOf(0.0, 0.0, 0.0), intr))
    }

    @Test fun absurdRotationReturnsNull() {
        assertNull(InertialModel.rotateScene(centre, doubleArrayOf(0.0, 1.6, 0.0), intr))
    }

    @Test fun centreMotionMatchesDirectProjection() {
        val (dx, dy, roll) = InertialModel.centreMotion(doubleArrayOf(0.02, -0.03, 0.01), intr)
        // Combined rotations differ from the single-axis small-angle values by second-order terms (< 1 px here).
        assertEquals(1000.0 * tan(0.03), dx.toDouble(), 1.0)
        assertEquals(1000.0 * tan(0.02), dy.toDouble(), 1.0)
        assertEquals(-0.01f, roll, 1e-6f)
    }

    // ---- calibrator ---------------------------------------------------------------------------------------------

    private fun feed(c: GyroCalibrator, gain: Float, n: Int = 40, noise: Float = 0f) {
        val rnd = java.util.Random(1)
        repeat(n) {
            val px = (rnd.nextGaussian() * 6).toFloat()
            val py = (rnd.nextGaussian() * 6).toFloat()
            c.update(px, py, 0f, px * gain + noise * rnd.nextGaussian().toFloat(), py * gain + noise * rnd.nextGaussian().toFloat(), 0f)
        }
    }

    @Test fun startsCalibratingAndBecomesActiveWhenGyroAgreesWithVision() {
        val c = GyroCalibrator()
        assertEquals(InertialState.Calibrating, c.state)
        feed(c, gain = 1.0f, n = 5)
        assertEquals(InertialState.Calibrating, c.state)
        feed(c, gain = 1.0f, n = 40, noise = 0.3f)
        assertEquals(InertialState.Active, c.state)
        assertEquals(1f, c.gains.x, 0.05f)
    }

    @Test fun learnsAFocalLengthStyleGainError() {
        val c = GyroCalibrator()
        feed(c, gain = 1.3f, n = 60, noise = 0.3f)
        assertEquals(InertialState.Active, c.state)
        assertEquals(1.3f, c.gains.x, 0.05f)
        assertEquals(1.3f, c.gains.y, 0.05f)
    }

    @Test fun aConsistentlyFlippedAxisIsLearnedAsANegativeGain() {
        val c = GyroCalibrator()
        feed(c, gain = -1.0f, n = 60, noise = 0.3f)
        assertEquals(InertialState.Active, c.state)
        assertEquals(-1f, c.gains.x, 0.05f)
        assertEquals(-1f, c.gains.y, 0.05f)
    }

    @Test fun aGainFarFromOneIsUnreliable() {
        val c = GyroCalibrator()
        feed(c, gain = 0.2f, n = 60, noise = 0.05f)
        assertEquals(InertialState.Unreliable, c.state)
    }

    @Test fun uncorrelatedGyroIsUnreliable() {
        val c = GyroCalibrator()
        val rnd = java.util.Random(7)
        repeat(60) { c.update(rnd.nextGaussian().toFloat() * 6, rnd.nextGaussian().toFloat() * 6, 0f, rnd.nextGaussian().toFloat() * 6, rnd.nextGaussian().toFloat() * 6, 0f) }
        assertEquals(InertialState.Unreliable, c.state)
    }

    @Test fun staticFramesCarryNoInformationAndResetClearsEverything() {
        val c = GyroCalibrator()
        repeat(100) { c.update(0.01f, 0.01f, 0f, 0.02f, -0.02f, 0f) }
        assertEquals(InertialState.Calibrating, c.state)
        feed(c, 1f)
        c.reset()
        assertEquals(InertialState.Calibrating, c.state)
        assertNotNull(c.gains)
        assertTrue(abs(c.gains.x - 1f) < 1e-6)
    }

    @Test fun anActiveCalibratorSurvivesABriefBadPatchButNotASustainedOne() {
        val c = GyroCalibrator()
        feed(c, gain = 1f, n = 60, noise = 0.3f)
        assertEquals(InertialState.Active, c.state)
        // A few frames of garbage (blur, outliers) must not flip it...
        val rnd = java.util.Random(3)
        repeat(4) { c.update(5f, 5f, 0f, rnd.nextGaussian().toFloat() * 20, rnd.nextGaussian().toFloat() * 20, 0f) }
        assertEquals(InertialState.Active, c.state)
        // ...but a long stretch of disagreement does.
        repeat(300) { c.update(rnd.nextGaussian().toFloat() * 6, rnd.nextGaussian().toFloat() * 6, 0f, rnd.nextGaussian().toFloat() * 6, rnd.nextGaussian().toFloat() * 6, 0f) }
        assertEquals(InertialState.Unreliable, c.state)
    }

    @Test fun moderatelyImperfectAgreementIsAccepted() {
        // Correlation about 0.65 and a 0.7 gain (like the field report) used to be rejected at the 0.7 boundary.
        val c = GyroCalibrator()
        val rnd = java.util.Random(5)
        repeat(80) {
            val p = (rnd.nextGaussian() * 6).toFloat()
            val m = 0.7f * p + (rnd.nextGaussian() * 4.5).toFloat()
            c.update(p, 0f, 0f, m, 0f, 0f)
            c.update(0f, p, 0f, 0f, m, 0f)
        }
        assertEquals(InertialState.Active, c.state)
        assertEquals(0.7f, c.gains.x, 0.15f)
    }
}
