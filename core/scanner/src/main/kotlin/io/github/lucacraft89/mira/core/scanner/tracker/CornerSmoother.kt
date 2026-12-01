// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.tracker

import kotlin.math.exp

/**
 * Critically damped spring on the 4 corner points. Uses the exact closed-form solution, so it is
 * deterministic and stable for any dt. Starting at rest it never overshoots the target.
 * [omega] is the natural frequency in rad/s (higher = snappier; ~20 settles in ~0.3 s).
 */
class CornerSmoother(private val omega: Float = 20f) {
    private val pos = FloatArray(8)
    private val vel = FloatArray(8)
    private var initialised = false

    /** Advance by [dtSeconds] toward [target] (4 points) and return the smoothed corners. */
    fun update(target: List<Point>, dtSeconds: Float): List<Point> {
        require(target.size == 4) { "target must contain exactly 4 points" }
        val t = FloatArray(8) { if (it % 2 == 0) target[it / 2].x else target[it / 2].y }
        if (!initialised) {
            t.copyInto(pos)
            vel.fill(0f)
            initialised = true
        } else if (dtSeconds > 0f) {
            val e = exp(-omega * dtSeconds)
            for (i in 0 until 8) {
                val d0 = pos[i] - t[i]
                val v0 = vel[i]
                val b = v0 + omega * d0
                pos[i] = t[i] + (d0 + b * dtSeconds) * e
                vel[i] = (v0 - omega * b * dtSeconds) * e
            }
        }
        return List(4) { Point(pos[it * 2], pos[it * 2 + 1]) }
    }

    /** Forget state; the next update snaps to its target. */
    fun reset() {
        initialised = false
        vel.fill(0f)
    }
}
