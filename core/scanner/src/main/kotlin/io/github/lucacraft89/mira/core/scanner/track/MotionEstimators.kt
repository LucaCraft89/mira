// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Camera motion between two frames as one similarity: the best-textured point of each cell of a ~48 cell grid is
 * tracked with pyramidal LK, then a robust similarity is fitted (independently moving things become outliers).
 */
class GlobalMotion(
    private val cellsTarget: Int = 48,
    private val radius: Int = 5,
    private val minTexture: Float = 12f,
    private val inlierThreshold: Float = 1.0f,
) {
    private val lk = LucasKanade()
    private val fit = SimilarityFit(cellsTarget * 2)

    /** Points tracked by the last call (for diagnostics). */
    var lastTracked = 0
        private set

    /** Why the last call returned null ([VisionMiss.None] when it did not). */
    var lastMiss = VisionMiss.None
        private set

    /**
     * @param prior expected motion (gyro or constant velocity) used as each point's starting displacement; null = 0
     */
    fun estimate(prev: Pyramid, cur: Pyramid, prior: Similarity?): MotionResult? {
        val w = prev.width
        val h = prev.height
        lastMiss = VisionMiss.FewPoints
        lastTracked = 0
        if (min(w, h) < 32 || prev.width != cur.width || prev.height != cur.height) return null
        val cols = max(2, sqrt(cellsTarget * w.toFloat() / h).roundToInt())
        val rows = max(2, (cellsTarget.toFloat() / cols).roundToInt())
        val cw = w.toFloat() / cols
        val ch = h.toFloat() / rows
        val margin = radius + 2f
        val scoreLevel = if (prev.levels > 1) 1 else 0
        val scoreK = 1f / (1 shl scoreLevel)
        var n = 0
        for (gy in 0 until rows) {
            for (gx in 0 until cols) {
                // Best of 3x3 candidates in the cell, scored cheaply on a coarser level.
                var bx = 0f
                var by = 0f
                var best = -1f
                for (j in 1..3) for (i in 1..3) {
                    val x = ((gx + i / 4f) * cw).coerceIn(margin, w - 1 - margin).toInt().toFloat()
                    val y = ((gy + j / 4f) * ch).coerceIn(margin, h - 1 - margin).toInt().toFloat()
                    val s = lk.cornerScore(prev, scoreLevel, (x * scoreK).toInt(), (y * scoreK).toInt(), 3)
                    if (s > best) { best = s; bx = x; by = y }
                }
                val g0 = if (prior != null) prior.applyX(bx, by) - bx else 0f
                val g1 = if (prior != null) prior.applyY(bx, by) - by else 0f
                if (!lk.track(prev, cur, bx, by, g0, g1, radius, prev.levels - 1, minTexture)) continue
                fit.px[n] = bx
                fit.py[n] = by
                fit.qx[n] = bx + lk.dx
                fit.qy[n] = by + lk.dy
                n++
            }
        }
        lastTracked = n
        val minIn = max(6, (0.3f * n).toInt())
        if (n < minIn) return null
        val short = min(w, h).toFloat()
        val r = fit.fit(n, inlierThreshold, minIn, 0.15f * short, 0.08f * short)
        lastMiss = if (r == null) VisionMiss.NoConsensus else VisionMiss.None
        return r
    }
}

/** Why vision gave no usable motion for a frame. */
enum class VisionMiss {
    None,
    /** Too few textured points could be tracked (flat scene, heavy blur, washed out, or too fast for the search). */
    FewPoints,
    /** Points were tracked but no single motion fits enough of them (a non-rigid scene, flicker, moiré). */
    NoConsensus,
    /** A motion was found but with too little support to trust. */
    LowConfidence,
}

/** A code's measured motion: its own similarity fit (when well conditioned) and its median offset from a reference. */
class LocalMotion(
    val fit: MotionResult?,
    /** Median displacement of the code's points beyond the reference (global) motion, tracking px. */
    val relX: Float,
    val relY: Float,
    val points: Int,
)

/**
 * Per-code motion: tracks a 4x4 grid of points *inside* the code's quad. This is what keeps an outline on a code that
 * does not move with the background — a code nearer than the background (parallax) or one held and moved by hand.
 * Codes are ideal LK targets (strong edges in both directions).
 *
 * It reports the code's displacement *relative to* the global motion. The caller only switches a code to its own
 * motion once that offset is consistently non-zero: a small region measures motion less precisely than the whole
 * frame (noticeably so under motion blur), so codes moving with the background keep the global estimate.
 */
class QuadRefiner(
    private val minSide: Float = 14f,
    private val inlierThreshold: Float = 1.0f,
) {
    private val lk = LucasKanade()
    private val fit = SimilarityFit(GRID * GRID)
    private val rx = FloatArray(GRID * GRID)
    private val ry = FloatArray(GRID * GRID)

    /**
     * @param quad the code's corners in the previous frame (tracking-image px)
     * @param guess expected motion of the code (global motion plus the code's own recent relative motion)
     * @param reference the global motion the offset is measured against
     * @return null when the code is too small or too few of its points could be tracked
     */
    fun measure(prev: Pyramid, cur: Pyramid, quad: List<Point>, guess: Similarity, reference: Similarity): LocalMotion? {
        val side = Quads.side(quad)
        if (side < minSide) return null
        val r = (side / 10f).toInt().coerceIn(2, 5)
        val (p0, p1, p2, p3) = quad
        var n = 0
        for (j in 0 until GRID) {
            val v = STEPS[j]
            for (i in 0 until GRID) {
                val u = STEPS[i]
                // Bilinear position inside the quad (TL, TR, BR, BL).
                val x = (1 - u) * (1 - v) * p0.x + u * (1 - v) * p1.x + u * v * p2.x + (1 - u) * v * p3.x
                val y = (1 - u) * (1 - v) * p0.y + u * (1 - v) * p1.y + u * v * p2.y + (1 - u) * v * p3.y
                if (x < r || y < r || x > prev.width - 1 - r || y > prev.height - 1 - r) continue
                val gx = guess.applyX(x, y) - x
                val gy = guess.applyY(x, y) - y
                if (!lk.track(prev, cur, x, y, gx, gy, r, 2, MIN_TEXTURE, 0.6f)) continue
                fit.px[n] = x
                fit.py[n] = y
                fit.qx[n] = x + lk.dx
                fit.qy[n] = y + lk.dy
                n++
            }
        }
        if (n < MIN_POINTS) return null
        var res = fit.fit(n, inlierThreshold, max(MIN_POINTS, (n + 1) / 2), 0.3f * side, 0.15f * side, 0.8f, 1.25f)
        // A code cannot jump far from where its own recent motion says it should be in one frame.
        if (res != null) {
            val c = Quads.centroid(quad)
            val ex = res.transform.applyX(c.x, c.y) - guess.applyX(c.x, c.y)
            val ey = res.transform.applyY(c.x, c.y) - guess.applyY(c.x, c.y)
            if (ex * ex + ey * ey > (0.6f * side) * (0.6f * side)) res = null
        }
        // Median offset from the reference over the fit's inliers (all points when there is no fit).
        var m = 0
        for (k in 0 until n) {
            if (res != null && !fit.inlier[k]) continue
            rx[m] = fit.qx[k] - reference.applyX(fit.px[k], fit.py[k])
            ry[m] = fit.qy[k] - reference.applyY(fit.px[k], fit.py[k])
            m++
        }
        return LocalMotion(res, median(rx, m), median(ry, m), n)
    }

    private fun median(a: FloatArray, n: Int): Float {
        java.util.Arrays.sort(a, 0, n)
        return if (n % 2 == 1) a[n / 2] else 0.5f * (a[n / 2 - 1] + a[n / 2])
    }

    private companion object {
        const val GRID = 4
        const val MIN_POINTS = 5
        const val MIN_TEXTURE = 6f
        val STEPS = floatArrayOf(0.12f, 0.37f, 0.63f, 0.88f)
    }
}
