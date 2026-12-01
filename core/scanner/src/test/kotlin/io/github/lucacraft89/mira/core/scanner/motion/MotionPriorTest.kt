// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import io.github.lucacraft89.mira.core.scanner.inertial.AxisMapping
import io.github.lucacraft89.mira.core.scanner.inertial.InertialModel
import io.github.lucacraft89.mira.core.scanner.inertial.Intrinsics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.util.Random
import kotlin.math.tan

class MotionPriorTest {
    private val w = 480
    private val h = 270

    /** Smooth random texture, larger than the frame so shifting never runs out of content. */
    private fun texture(seed: Long): (Int, Int) -> Int {
        val rnd = Random(seed)
        val bw = w + 400
        val bh = h + 400
        val noise = FloatArray(bw * bh) { rnd.nextFloat() * 255f }
        // 3 box-blur passes -> blobs of a few pixels, trackable at every pyramid level.
        var cur = noise
        repeat(3) {
            val out = FloatArray(bw * bh)
            for (y in 1 until bh - 1) for (x in 1 until bw - 1) {
                var s = 0f
                for (dy in -1..1) for (dx in -1..1) s += cur[(y + dy) * bw + x + dx]
                out[y * bw + x] = s / 9f
            }
            cur = out
        }
        // Stretch contrast to use the 8-bit range.
        val mn = cur.min(); val mx = cur.max()
        return { x, y -> (((cur[(y + 200) * bw + (x + 200)] - mn) / (mx - mn)) * 255f).toInt().coerceIn(0, 255) }
    }

    private fun frame(tex: (Int, Int) -> Int, shiftX: Int, shiftY: Int): GrayImage {
        val d = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) d[y * w + x] = tex(x + shiftX, y + shiftY).toByte()
        return GrayImage(d, w, h)
    }

    @Test fun aPriorLetsTheSearchFollowAMoveFarBeyondItsNormalRange() {
        val tex = texture(11)
        val prev = frame(tex, 0, 0)
        // The scene content moves by (-90, -50): the camera panned right/down by that much.
        val cur = frame(tex, 90, 50)
        val prior = Similarity(1f, 0f, -88f, -49f) // gyro-ish estimate, off by ~2 px
        val result = MotionEstimator().estimate(prev, cur, prior)
        assertNotNull("with a prior the estimator must lock on", result)
        assertEquals(-90f, result!!.transform.tx, 0.7f)
        assertEquals(-50f, result.transform.ty, 0.7f)
        assertEquals(1f, result.transform.scale, 0.01f)
    }

    @Test fun aWrongPriorFallsBackToANullOrCorrectResultNeverAConfidentWrongOne() {
        val tex = texture(12)
        val prev = frame(tex, 0, 0)
        val cur = frame(tex, 6, 3) // small true motion (-6,-3)
        val badPrior = Similarity(1f, 0f, 25f, -20f)
        val r = MotionEstimator().estimate(prev, cur, badPrior)
        if (r != null && r.confidence > 0.5f) {
            // If it claims confidence it must be right.
            assertEquals(-6f, r.transform.tx, 1.0f)
            assertEquals(-3f, r.transform.ty, 1.0f)
        }
    }

    @Test fun priorDefaultsToNoPriorAndSmallMotionStillWorks() {
        val tex = texture(13)
        val r = MotionEstimator().estimate(frame(tex, 0, 0), frame(tex, 7, 4))!!
        assertEquals(-7f, r.transform.tx, 0.5f)
        assertEquals(-4f, r.transform.ty, 0.5f)
    }

    @Test fun gyroSimilarityMatchesTheCentreShiftAndRoll() {
        val intr = Intrinsics(focalPx = 1000f, cx = 540f, cy = 1200f)
        // Yaw the camera (device y axis) by 0.05 rad in portrait: scene slides right by ~f*tan(0.05).
        val cam = AxisMapping.deviceToCamera(doubleArrayOf(0.0, 0.05, 0.0), 0)
        val sim = InertialModel.similarityFor(cam, intr)!!
        assertEquals(1f, sim.scale, 1e-4f)
        val (nx, ny) = sim.apply(540f, 1200f)
        assertEquals(1000f * tan(0.05f), nx - 540f, 0.05f)
        assertEquals(0f, ny - 1200f, 0.05f)
        // A pure roll rotates the scene about the centre and leaves the centre in place.
        val roll = InertialModel.similarityFor(doubleArrayOf(0.0, 0.0, 0.1), intr)!!
        val (cxp, cyp) = roll.apply(540f, 1200f)
        assertEquals(540f, cxp, 0.01f)
        assertEquals(1200f, cyp, 0.01f)
        assertEquals(-0.1f, roll.rotation, 1e-4f)
    }
}
