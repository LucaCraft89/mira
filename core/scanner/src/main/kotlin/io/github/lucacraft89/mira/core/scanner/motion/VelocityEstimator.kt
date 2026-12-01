// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import kotlin.math.hypot

/**
 * Smoothed global camera velocity (viewfinder px/s) from per-frame motion estimates, used to extrapolate the
 * overlay to display time. Failed estimates decay the velocity instead of freezing it, so a lost track never
 * keeps flinging outlines in the last direction.
 */
class VelocityEstimator(
    private val smoothing: Float = 0.5f,
    private val decayOnFailure: Float = 0.6f,
    /** Frame gaps outside this range (ms) are treated as discontinuities and ignored. */
    private val minDtMs: Float = 4f,
    private val maxDtMs: Float = 250f,
    /** Anything faster than this is a tracking glitch, not hand motion. */
    private val maxSpeedPxPerSec: Float = 20_000f,
) {
    var vx = 0f
        private set
    var vy = 0f
        private set

    /** @param shiftX/shiftY image-centre displacement between the two frames, in viewfinder px. */
    fun onShift(shiftX: Float, shiftY: Float, dtMs: Float) {
        if (dtMs < minDtMs || dtMs > maxDtMs) return
        val sx = shiftX / dtMs * 1000f
        val sy = shiftY / dtMs * 1000f
        if (hypot(sx, sy) > maxSpeedPxPerSec) return
        vx += (sx - vx) * smoothing
        vy += (sy - vy) * smoothing
    }

    fun onFailure() {
        vx *= decayOnFailure
        vy *= decayOnFailure
        if (hypot(vx, vy) < 1f) { vx = 0f; vy = 0f }
    }

    fun reset() {
        vx = 0f
        vy = 0f
    }
}
