// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import kotlin.math.min
import kotlin.math.sqrt

/** A fitted motion with its support. [confidence] in 0..1. */
data class MotionResult(val transform: Similarity, val inliers: Int, val total: Int, val rmsPx: Float, val confidence: Float)

/**
 * Robust similarity fit to point correspondences p -> q: deterministic RANSAC over all well-separated pairs (two
 * correspondences define a similarity exactly), then iterated least squares on the inliers. Points live in the
 * caller's arrays; [inlier] flags are filled for the final model. Allocation free. Not thread safe.
 */
class SimilarityFit(capacity: Int) {
    val px = FloatArray(capacity)
    val py = FloatArray(capacity)
    val qx = FloatArray(capacity)
    val qy = FloatArray(capacity)
    val inlier = BooleanArray(capacity)

    /**
     * @param n number of correspondences in the arrays
     * @param threshold inlier distance (px)
     * @param minSeparation two points closer than this cannot form a hypothesis (poor conditioning)
     * @param minSpread inliers' RMS distance from their centroid must reach this (px), else scale/rotation are unknown
     */
    fun fit(
        n: Int, threshold: Float, minInliers: Int, minSeparation: Float, minSpread: Float,
        minScale: Float = 0.75f, maxScale: Float = 1.33f,
    ): MotionResult? {
        if (n < 2) return null
        // Centre for conditioning.
        var cx = 0f
        var cy = 0f
        for (i in 0 until n) { cx += px[i]; cy += py[i] }
        cx /= n; cy /= n
        val thr2 = threshold * threshold
        val sep2 = minSeparation * minSeparation
        val s2lo = minScale * minScale
        val s2hi = maxScale * maxScale

        var bestCount = 0
        var bestRes = Float.MAX_VALUE
        var ba = 1f; var bb = 0f; var btx = 0f; var bty = 0f
        for (i in 0 until n - 1) {
            for (j in i + 1 until n) {
                val vx = px[j] - px[i]
                val vy = py[j] - py[i]
                val d2 = vx * vx + vy * vy
                if (d2 < sep2) continue
                val wx = qx[j] - qx[i]
                val wy = qy[j] - qy[i]
                val a = (vx * wx + vy * wy) / d2
                val b = (vx * wy - vy * wx) / d2
                val s2 = a * a + b * b
                if (s2 < s2lo || s2 > s2hi) continue
                val ix = px[i] - cx
                val iy = py[i] - cy
                val tx = qx[i] - cx - (a * ix - b * iy)
                val ty = qy[i] - cy - (b * ix + a * iy)
                var cnt = 0
                var res = 0f
                for (k in 0 until n) {
                    val x = px[k] - cx
                    val y = py[k] - cy
                    val ex = a * x - b * y + tx - (qx[k] - cx)
                    val ey = b * x + a * y + ty - (qy[k] - cy)
                    val e2 = ex * ex + ey * ey
                    if (e2 < thr2) { cnt++; res += e2 }
                }
                if (cnt > bestCount || (cnt == bestCount && res < bestRes)) {
                    bestCount = cnt; bestRes = res; ba = a; bb = b; btx = tx; bty = ty
                }
            }
        }
        if (bestCount < minInliers) return null

        var a = ba.toDouble(); var b = bb.toDouble(); var tx = btx.toDouble(); var ty = bty.toDouble()
        var count = 0
        for (iter in 0 until 4) {
            count = classify(n, cx, cy, a, b, tx, ty, thr2)
            if (count < minInliers) return null
            val m = leastSquares(n, cx, cy) ?: return null
            val moved = kotlin.math.abs(m[0] - a) + kotlin.math.abs(m[1] - b) + 1e-3 * (kotlin.math.abs(m[2] - tx) + kotlin.math.abs(m[3] - ty))
            a = m[0]; b = m[1]; tx = m[2]; ty = m[3]
            if (moved < 1e-7) break
        }
        count = classify(n, cx, cy, a, b, tx, ty, thr2)
        if (count < minInliers) return null
        val s2 = a * a + b * b
        if (s2 < s2lo || s2 > s2hi) return null

        var res2 = 0.0
        var mx = 0.0; var my = 0.0
        for (k in 0 until n) {
            if (!inlier[k]) continue
            val x = px[k] - cx
            val y = py[k] - cy
            val ex = a * x - b * y + tx - (qx[k] - cx)
            val ey = b * x + a * y + ty - (qy[k] - cy)
            res2 += ex * ex + ey * ey
            mx += x; my += y
        }
        mx /= count; my /= count
        var spread = 0.0
        for (k in 0 until n) {
            if (!inlier[k]) continue
            val x = px[k] - cx - mx
            val y = py[k] - cy - my
            spread += x * x + y * y
        }
        if (sqrt(spread / count) < minSpread) return null

        // Back to raw coordinates: q = A(p - c) + t + c.
        val rawTx = tx + cx - (a * cx - b * cy)
        val rawTy = ty + cy - (b * cx + a * cy)
        val t = Similarity(a.toFloat(), b.toFloat(), rawTx.toFloat(), rawTy.toFloat())
        if (!t.isFinite) return null
        val rms = sqrt(res2 / count).toFloat()
        val frac = count.toFloat() / n
        val conf = (frac * min(1f, count / 16f) * (1f - 0.5f * min(1f, rms / threshold))).coerceIn(0f, 1f)
        return MotionResult(t, count, n, rms, conf)
    }

    private fun classify(n: Int, cx: Float, cy: Float, a: Double, b: Double, tx: Double, ty: Double, thr2: Float): Int {
        var c = 0
        for (k in 0 until n) {
            val x = px[k] - cx
            val y = py[k] - cy
            val ex = a * x - b * y + tx - (qx[k] - cx)
            val ey = b * x + a * y + ty - (qy[k] - cy)
            inlier[k] = ex * ex + ey * ey < thr2
            if (inlier[k]) c++
        }
        return c
    }

    private val out = DoubleArray(4)

    /** Closed-form least-squares similarity over the inliers (coordinates centred on cx, cy). */
    private fun leastSquares(n: Int, cx: Float, cy: Float): DoubleArray? {
        var cnt = 0
        var mpx = 0.0; var mpy = 0.0; var mqx = 0.0; var mqy = 0.0
        for (i in 0 until n) {
            if (!inlier[i]) continue
            cnt++
            mpx += px[i] - cx; mpy += py[i] - cy; mqx += qx[i] - cx; mqy += qy[i] - cy
        }
        if (cnt < 2) return null
        mpx /= cnt; mpy /= cnt; mqx /= cnt; mqy /= cnt
        var n1 = 0.0; var n2 = 0.0; var den = 0.0
        for (i in 0 until n) {
            if (!inlier[i]) continue
            val x = px[i] - cx - mpx
            val y = py[i] - cy - mpy
            val xx = qx[i] - cx - mqx
            val yy = qy[i] - cy - mqy
            n1 += x * xx + y * yy
            n2 += x * yy - y * xx
            den += x * x + y * y
        }
        if (den < 1e-9) return null
        val a = n1 / den
        val b = n2 / den
        out[0] = a; out[1] = b
        out[2] = mqx - (a * mpx - b * mpy)
        out[3] = mqy - (b * mpx + a * mpy)
        return if (out.all { it.isFinite() }) out else null
    }
}
