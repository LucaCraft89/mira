// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.tracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerSmootherTest {
    private fun quad(x0: Float) = listOf(Point(x0, 0f), Point(x0 + 10, 0f), Point(x0 + 10, 10f), Point(x0, 10f))

    @Test fun firstUpdateSnapsToTarget() {
        val s = CornerSmoother()
        assertEquals(quad(5f), s.update(quad(5f), 0.016f))
    }

    @Test fun convergesWithoutOvershoot() {
        val s = CornerSmoother(omega = 20f)
        s.update(quad(0f), 0.016f)
        val target = quad(100f)
        var prev = 0f
        repeat(200) {
            val out = s.update(target, 0.016f)
            val x = out[0].x
            assertTrue("overshoot: $x", x <= 100f + 1e-3f)
            assertTrue("not monotonic", x >= prev - 1e-4f)
            prev = x
        }
        s.update(target, 0.016f).forEachIndexed { i, p ->
            assertEquals(target[i].x, p.x, 0.01f)
            assertEquals(target[i].y, p.y, 0.01f)
        }
    }

    @Test fun deterministicAndStepSizeIndependent() {
        fun run(steps: Int, dt: Float): Float {
            val s = CornerSmoother()
            s.update(quad(0f), dt)
            var out = 0f
            repeat(steps) { out = s.update(quad(50f), dt)[0].x }
            return out
        }
        assertEquals(run(10, 0.05f), run(10, 0.05f), 0f)
        assertEquals(run(1, 0.5f), run(50, 0.01f), 0.01f)
    }

    @Test fun resetSnapsAgain() {
        val s = CornerSmoother()
        s.update(quad(0f), 0.016f)
        s.reset()
        assertEquals(quad(70f), s.update(quad(70f), 0.016f))
    }
}
