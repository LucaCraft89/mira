// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import kotlin.math.abs

/**
 * Learns, online, how gyroscope readings turn into image motion — no axis conventions, focal length or display
 * rotation assumed. Each sharp frame gives a pair
 *
 *   g = ∫ω dt over the frame interval (rad, 3 device axes)   ->   m = (dx / W, dy / W, dθ)
 *
 * where dx, dy is the image-centre shift (px, normalised by image width W and zoom) and dθ the in-plane rotation
 * measured by vision. A forgetting least-squares fit gives a 3x3 matrix M with m ≈ M g. The matrix absorbs the axis
 * mapping, the signs, the focal length and even a mirrored front camera; the old hand-derived model
 * (axis mapping + focal length + per-axis gains + lag search) needed all of those right before it could be trusted.
 *
 * Camera and gyro clocks differ by a device-specific offset, so one fit is kept per candidate lag and the one that
 * predicts best (out-of-sample: each frame is scored *before* it is learned) is used. Thread-safe.
 */
class GyroMotionModel(
    val lagsMs: IntArray = IntArray(13) { -40 + 10 * it }, // -40..80 ms
    private val forget: Double = 0.98,
    private val ridge: Double = 1e-6,
    /** Frames with less motion than this (normalised shift or rad) carry no information and are skipped. */
    private val minSignal: Double = 0.0015,
    private val minSamples: Double = 15.0,
    private val promoteR2: Double = 0.75,
    private val demoteR2: Double = 0.5,
) {
    private class Fit {
        val a = DoubleArray(9) // Σ g gᵀ
        val b = DoubleArray(9) // Σ m gᵀ (row k = output k)
        val sse = DoubleArray(3)
        val sst = DoubleArray(3)
        var n = 0.0
        val m = DoubleArray(9)
        var solved = false

        fun reset() {
            a.fill(0.0); b.fill(0.0); sse.fill(0.0); sst.fill(0.0); n = 0.0; m.fill(0.0); solved = false
        }

        fun r2(k: Int): Double = if (sst[k] > SIGNAL_ENERGY) 1.0 - sse[k] / sst[k] else Double.NaN
    }

    private val fits = Array(lagsMs.size) { Fit() }
    private var best = lagsMs.indexOfFirst { it == 0 }.coerceAtLeast(0)

    @get:Synchronized
    var trusted = false
        private set

    val lagMs: Int @Synchronized get() = lagsMs[best]
    val r2x: Float @Synchronized get() = fits[best].r2(0).toFloat()
    val r2y: Float @Synchronized get() = fits[best].r2(1).toFloat()
    val samples: Float @Synchronized get() = fits[best].n.toFloat()

    @Synchronized
    fun reset() {
        fits.forEach { it.reset() }
        best = lagsMs.indexOfFirst { it == 0 }.coerceAtLeast(0)
        trusted = false
    }

    /**
     * One vision measurement over the frame interval [fromNs]..[toNs] (camera clock).
     * @param measured (dx/W, dy/W, dθ)
     */
    @Synchronized
    fun observe(gyro: GyroBuffer, fromNs: Long, toNs: Long, measured: DoubleArray) {
        var any = false
        for ((i, lag) in lagsMs.withIndex()) {
            val g = gyro.integrate(fromNs + lag * 1_000_000L, toNs + lag * 1_000_000L) ?: continue
            if (abs(measured[0]) + abs(measured[1]) < minSignal && abs(g[0]) + abs(g[1]) + abs(g[2]) < minSignal) continue
            any = true
            update(fits[i], g, measured)
        }
        if (!any) return
        // Lower unexplained variance wins; a challenger must be clearly (relatively) better, so the choice does not
        // flap between neighbours. Relative, because at R² ≈ 0.99 a wrong lag shows only as a few times more residual.
        var bestScore = score(fits[best])
        for (i in fits.indices) {
            val s = score(fits[i])
            if (s < bestScore * 0.8) { best = i; bestScore = s }
        }
        val f = fits[best]
        val ok = axesOk(f, if (trusted) demoteR2 else promoteR2)
        trusted = f.n >= minSamples && ok
    }

    /** Predicted (dx/W, dy/W, dθ) over [fromNs]..[toNs], or null when not trusted or the gyro has no data. */
    @Synchronized
    fun predict(gyro: GyroBuffer, fromNs: Long, toNs: Long): DoubleArray? {
        if (!trusted) return null
        val f = fits[best]
        val lag = lagsMs[best] * 1_000_000L
        val g = gyro.integrate(fromNs + lag, toNs + lag) ?: return null
        return apply(f, g)
    }

    private fun update(f: Fit, g: DoubleArray, m: DoubleArray) {
        // Score with the model as it was (honest prediction error), then learn. Scoring starts once the fit is warm:
        // the huge errors of its first frames would otherwise dominate every candidate alike for ~1/(1-forget)
        // frames and hide which lag is right.
        if (f.solved && f.n >= WARM_SAMPLES) {
            val p = apply(f, g)
            for (k in 0 until 3) {
                val e = m[k] - p[k]
                f.sse[k] = f.sse[k] * forget + e * e
                f.sst[k] = f.sst[k] * forget + m[k] * m[k]
            }
        }
        for (r in 0 until 3) for (c in 0 until 3) {
            f.a[r * 3 + c] = f.a[r * 3 + c] * forget + g[r] * g[c]
            f.b[r * 3 + c] = f.b[r * 3 + c] * forget + m[r] * g[c]
        }
        f.n = f.n * forget + 1.0
        f.solved = solve(f)
    }

    /** M = B (A + ridge I)^-1 */
    private fun solve(f: Fit): Boolean {
        val a = f.a.copyOf()
        val tr = a[0] + a[4] + a[8]
        val reg = ridge + 1e-4 * tr
        a[0] += reg; a[4] += reg; a[8] += reg
        val inv = invert3(a) ?: return false
        for (r in 0 until 3) for (c in 0 until 3) {
            f.m[r * 3 + c] = f.b[r * 3] * inv[c] + f.b[r * 3 + 1] * inv[3 + c] + f.b[r * 3 + 2] * inv[6 + c]
        }
        return f.m.all { it.isFinite() }
    }

    private fun apply(f: Fit, g: DoubleArray) = DoubleArray(3) { k -> f.m[k * 3] * g[0] + f.m[k * 3 + 1] * g[1] + f.m[k * 3 + 2] * g[2] }

    /** Mean unexplained variance (1 - R²) over the excited image axes; lower is better. */
    private fun score(f: Fit): Double {
        if (!f.solved) return Double.POSITIVE_INFINITY
        var s = 0.0
        var k = 0
        for (i in 0 until 2) { val r = f.r2(i); if (!r.isNaN()) { s += 1.0 - r; k++ } }
        return if (k == 0) Double.POSITIVE_INFINITY else s / k
    }

    private fun axesOk(f: Fit, minR2: Double): Boolean {
        if (!f.solved) return false
        var excited = 0
        for (i in 0 until 2) {
            val r = f.r2(i)
            if (r.isNaN()) continue
            excited++
            if (r < minR2) return false
        }
        return excited > 0
    }

    private fun invert3(m: DoubleArray): DoubleArray? {
        val det = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
        if (abs(det) < 1e-30) return null
        val id = 1.0 / det
        return doubleArrayOf(
            (m[4] * m[8] - m[5] * m[7]) * id, (m[2] * m[7] - m[1] * m[8]) * id, (m[1] * m[5] - m[2] * m[4]) * id,
            (m[5] * m[6] - m[3] * m[8]) * id, (m[0] * m[8] - m[2] * m[6]) * id, (m[2] * m[3] - m[0] * m[5]) * id,
            (m[3] * m[7] - m[4] * m[6]) * id, (m[1] * m[6] - m[0] * m[7]) * id, (m[0] * m[4] - m[1] * m[3]) * id,
        )
    }

    private companion object {
        /** Accumulated squared signal below which an axis counts as never excited (≈ a few frames of 1 px motion). */
        const val SIGNAL_ENERGY = 2e-4

        /** Samples a fit needs before its predictions are scored. */
        const val WARM_SAMPLES = 6.0
    }
}
