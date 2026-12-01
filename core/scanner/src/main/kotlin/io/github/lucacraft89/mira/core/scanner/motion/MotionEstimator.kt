// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class MotionConfig(
    /** Pyramid levels (2x2 box downsampling each). Reduced automatically for small images. */
    val levels: Int = 4,
    val gridCols: Int = 8,
    val gridRows: Int = 6,
    /** Patch is (2r+1)^2 pixels at every pyramid level. */
    val patchRadius: Int = 5,
    val maxIterations: Int = 8,
    /** Min per-pixel Shi-Tomasi eigenvalue (gradient^2 per pixel) for a patch to be tracked. */
    val minGradientEnergy: Float = 25f,
    /** With a motion prior, blurred (low-gradient) patches are still worth tracking: the prior keeps them honest. */
    val minGradientEnergyWithPrior: Float = 10f,
    /** Max residual energy / template energy after tracking. */
    val maxResidualRatio: Float = 0.5f,
    /** Inlier reprojection threshold in pixels (level 0). */
    val inlierThreshold: Float = 1.0f,
    val minInliers: Int = 6,
    val minInliersWithPrior: Int = 4,
    val minInlierFraction: Float = 0.3f,
    val minScale: Float = 0.7f,
    val maxScale: Float = 1.4f,
    /** Min RMS spread of inliers around their centroid, as fraction of min(width,height). */
    val minSpread: Float = 0.08f,
)

/**
 * Global frame-to-frame motion (similarity) estimator.
 *
 * Algorithm: 2x2-box pyramids; a grid of patches on the previous frame, filtered by Shi-Tomasi
 * min-eigenvalue (rejects flat areas and edge-only patches suffering the aperture problem); each
 * patch is tracked coarse-to-fine with mean-compensated Lucas-Kanade (translation, bilinear
 * sampling, Gauss-Newton using the template gradient so the 2x2 system is inverted once per
 * level); then a similarity is fit to the correspondences: deterministic RANSAC over all
 * well-separated point pairs (two correspondences define a similarity exactly), followed by
 * least-squares refits on the inlier set. Independently moving objects become outliers.
 *
 * Not thread safe (reuses scratch buffers). Allocation-free in steady state.
 */
class MotionEstimator(private val config: MotionConfig = MotionConfig()) {

    private class Pyramid {
        var levels = 0
        var width = 0
        var height = 0
        val data = arrayOfNulls<ByteArray>(MAX_LEVELS)
        val ws = IntArray(MAX_LEVELS)
        val hs = IntArray(MAX_LEVELS)
        private var owned: ByteArray? = null

        fun build(img: GrayImage, wantedLevels: Int, copy: Boolean) {
            width = img.width
            height = img.height
            var n = 1
            while (n < wantedLevels && n < MAX_LEVELS && (min(width, height) shr n) >= 24) n++
            levels = n
            val src: ByteArray
            if (copy) {
                var o = owned
                if (o == null || o.size != width * height) {
                    o = ByteArray(width * height)
                    owned = o
                }
                System.arraycopy(img.data, 0, o, 0, width * height)
                src = o
            } else {
                src = img.data
            }
            data[0] = src
            ws[0] = width
            hs[0] = height
            for (l in 1 until n) {
                val w2 = ws[l - 1] shr 1
                val h2 = hs[l - 1] shr 1
                ws[l] = w2
                hs[l] = h2
                var dst = data[l]
                if (dst == null || dst.size != w2 * h2) {
                    dst = ByteArray(w2 * h2)
                    data[l] = dst
                }
                val s = data[l - 1]!!
                val sw = ws[l - 1]
                for (y in 0 until h2) {
                    var i0 = 2 * y * sw
                    var i1 = i0 + sw
                    var o = y * w2
                    for (x in 0 until w2) {
                        val v = (s[i0].toInt() and 0xFF) + (s[i0 + 1].toInt() and 0xFF) +
                            (s[i1].toInt() and 0xFF) + (s[i1 + 1].toInt() and 0xFF)
                        dst[o++] = ((v + 2) shr 2).toByte()
                        i0 += 2
                        i1 += 2
                    }
                }
            }
        }
    }

    // Cached pyramids for the single-argument API.
    private var prevPyr = Pyramid()
    private var curPyr = Pyramid()
    private var hasPrev = false

    // Scratch pyramids for the two-argument API.
    private val scratchA = Pyramid()
    private val scratchB = Pyramid()

    private val maxPts = config.gridCols * config.gridRows
    private val px = FloatArray(maxPts)
    private val py = FloatArray(maxPts)
    private val qx = FloatArray(maxPts)
    private val qy = FloatArray(maxPts)
    private val inl = BooleanArray(maxPts)

    private val side = 2 * config.patchRadius + 3
    private val tmpl = FloatArray(side * side)
    private val gxs = FloatArray(side * side)
    private val gys = FloatArray(side * side)

    // Per-patch template statistics (written by prepareTemplate).
    private var sxx = 0f
    private var sxy = 0f
    private var syy = 0f
    private var tVar = 0f
    private var gSumX = 0f
    private var gSumY = 0f
    private var trackDx = 0f
    private var trackDy = 0f

    /** Forgets the cached previous frame used by [estimate] (single argument). */
    fun reset() {
        hasPrev = false
    }

    /**
     * Estimates motion from the previously supplied frame to [cur] and keeps [cur] as the new
     * previous frame (copied, so the caller may reuse its buffer). Returns null for the first
     * frame, after [reset], on size change, or when motion cannot be estimated.
     */
    fun estimate(cur: GrayImage, prior: Similarity? = null): MotionResult? {
        val c = curPyr
        c.build(cur, config.levels, copy = true)
        val result = if (hasPrev && prevPyr.width == c.width && prevPyr.height == c.height) {
            run(prevPyr, c, prior)
        } else {
            null
        }
        val t = prevPyr
        prevPyr = curPyr
        curPyr = t
        hasPrev = true
        return result
    }

    /**
     * Transform mapping point positions in [prev] to their positions in [cur]. Null when the
     * sizes differ or the motion cannot be estimated reliably.
     */
    fun estimate(prev: GrayImage, cur: GrayImage, prior: Similarity? = null): MotionResult? {
        if (prev.width != cur.width || prev.height != cur.height) return null
        scratchA.build(prev, config.levels, copy = false)
        scratchB.build(cur, config.levels, copy = false)
        return run(scratchA, scratchB, prior)
    }

    // ---------------------------------------------------------------------------------------

    /** Expected motion (e.g. from the gyro) used to start each patch's search near the answer; null = start at zero. */
    private var prior: Similarity? = null

    private fun run(prev: Pyramid, cur: Pyramid, priorMotion: Similarity?): MotionResult? {
        prior = priorMotion
        val w = prev.width
        val h = prev.height
        if (min(w, h) < 32 || prev.levels != cur.levels) return null
        val cols = config.gridCols
        val rows = config.gridRows
        var n = 0
        for (gy in 0 until rows) {
            for (gx in 0 until cols) {
                val cx = (gx + 0.5f) * w / cols
                val cy = (gy + 0.5f) * h / rows
                if (!trackPatch(prev, cur, cx, cy)) continue
                px[n] = cx
                py[n] = cy
                qx[n] = cx + trackDx
                qy[n] = cy + trackDy
                n++
            }
        }
        val needed = if (prior != null) config.minInliersWithPrior else config.minInliers
        if (n < needed) return null
        val minIn = max(needed, (config.minInlierFraction * n).toInt())
        return fit(n, w, h, minIn)
    }

    /** Tracks one patch centred at (cx,cy) of level 0; result in trackDx/trackDy. */
    private fun trackPatch(prev: Pyramid, cur: Pyramid, cx: Float, cy: Float): Boolean {
        val r = config.patchRadius
        val pixels = (2 * r + 1) * (2 * r + 1)
        // Texture test on level 0.
        prepareTemplate(prev, 0, cx, cy)
        val minEnergy = if (prior != null) config.minGradientEnergyWithPrior else config.minGradientEnergy
        if (minEig() / pixels < minEnergy) return false
        if (tVar < 1f) return false

        // Start the coarse-to-fine search at the prior's displacement for this patch (in coarsest-level pixels).
        val p = prior
        val coarse = 1f / (1 shl (prev.levels - 1))
        var dx = if (p != null) (p.applyX(cx, cy) - cx) * coarse else 0f
        var dy = if (p != null) (p.applyY(cx, cy) - cy) * coarse else 0f
        for (l in prev.levels - 1 downTo 0) {
            val scale = 1f / (1 shl l)
            val lcx = cx * scale
            val lcy = cy * scale
            prepareTemplate(prev, l, lcx, lcy)
            val det = sxx * syy - sxy * sxy
            if (minEig() / pixels >= 1f && det > 1e-3f) {
                val cd = cur.data[l]!!
                val cw = cur.ws[l]
                val ch = cur.hs[l]
                for (it in 0 until config.maxIterations) {
                    var bx = 0f
                    var by = 0f
                    var se = 0f
                    for (j in 0 until 2 * r + 1) {
                        val yy = lcy + dy + (j - r)
                        var k = (j + 1) * side + 1
                        for (i in 0 until 2 * r + 1) {
                            val e = sample(cd, cw, ch, lcx + dx + (i - r), yy) - tmpl[k]
                            bx += gxs[k] * e
                            by += gys[k] * e
                            se += e
                            k++
                        }
                    }
                    // Mean-compensated: remove the mean error (brightness change) from b.
                    val mean = se / pixels
                    bx -= mean * gSumX
                    by -= mean * gSumY
                    val ddx = -(syy * bx - sxy * by) / det
                    val ddy = -(sxx * by - sxy * bx) / det
                    if (ddx.isNaN() || ddy.isNaN()) return false
                    val lim = r.toFloat()
                    dx += ddx.coerceIn(-lim, lim)
                    dy += ddy.coerceIn(-lim, lim)
                    if (ddx * ddx + ddy * ddy < 1e-4f) break
                }
            }
            if (l > 0) {
                dx *= 2f
                dy *= 2f
            }
        }
        // Residual check at level 0.
        val fx = cx + dx
        val fy = cy + dy
        if (fx < 0f || fy < 0f || fx > prev.width - 1f || fy > prev.height - 1f) return false
        prepareTemplate(prev, 0, cx, cy)
        val cd = cur.data[0]!!
        var se = 0f
        var se2 = 0f
        for (j in 0 until 2 * r + 1) {
            val yy = fy + (j - r)
            var k = (j + 1) * side + 1
            for (i in 0 until 2 * r + 1) {
                val e = sample(cd, cur.ws[0], cur.hs[0], fx + (i - r), yy) - tmpl[k]
                se += e
                se2 += e * e
                k++
            }
        }
        val resid = se2 - se * se / pixels
        if (!(resid <= config.maxResidualRatio * tVar)) return false
        trackDx = dx
        trackDy = dy
        return true
    }

    private fun minEig(): Float {
        val tr = sxx + syy
        val det = sxx * syy - sxy * sxy
        val disc = max(0f, tr * tr - 4f * det)
        return 0.5f * (tr - sqrt(disc))
    }

    /**
     * Samples the template window (with 1px margin) and derives gradients, the mean-compensated
     * normal matrix and the template variance energy (sum of squared deviations).
     */
    private fun prepareTemplate(p: Pyramid, level: Int, cx: Float, cy: Float) {
        val r = config.patchRadius
        val d = p.data[level]!!
        val w = p.ws[level]
        val h = p.hs[level]
        val off = r + 1
        for (j in 0 until side) {
            val yy = cy + (j - off)
            for (i in 0 until side) {
                tmpl[j * side + i] = sample(d, w, h, cx + (i - off), yy)
            }
        }
        var axx = 0f
        var axy = 0f
        var ayy = 0f
        var sgx = 0f
        var sgy = 0f
        var sm = 0f
        var sm2 = 0f
        val m = 2 * r + 1
        for (j in 1..m) {
            for (i in 1..m) {
                val k = j * side + i
                val gx = 0.5f * (tmpl[k + 1] - tmpl[k - 1])
                val gy = 0.5f * (tmpl[k + side] - tmpl[k - side])
                gxs[k] = gx
                gys[k] = gy
                axx += gx * gx
                axy += gx * gy
                ayy += gy * gy
                sgx += gx
                sgy += gy
                val t = tmpl[k]
                sm += t
                sm2 += t * t
            }
        }
        val n = (m * m).toFloat()
        sxx = axx - sgx * sgx / n
        sxy = axy - sgx * sgy / n
        syy = ayy - sgy * sgy / n
        gSumX = sgx
        gSumY = sgy
        tVar = sm2 - sm * sm / n
    }

    private fun sample(d: ByteArray, w: Int, h: Int, x: Float, y: Float): Float {
        var xx = x
        var yy = y
        if (xx < 0f) xx = 0f else if (xx > w - 1.001f) xx = w - 1.001f
        if (yy < 0f) yy = 0f else if (yy > h - 1.001f) yy = h - 1.001f
        val x0 = xx.toInt()
        val y0 = yy.toInt()
        val fx = xx - x0
        val fy = yy - y0
        val i = y0 * w + x0
        val a = (d[i].toInt() and 0xFF).toFloat()
        val b = (d[i + 1].toInt() and 0xFF).toFloat()
        val c = (d[i + w].toInt() and 0xFF).toFloat()
        val e = (d[i + w + 1].toInt() and 0xFF).toFloat()
        val top = a + (b - a) * fx
        val bot = c + (e - c) * fx
        return top + (bot - top) * fy
    }

    // ------------------------------- similarity fitting ------------------------------------

    private var fa = 0.0
    private var fb = 0.0
    private var ftx = 0.0
    private var fty = 0.0

    /** Least squares similarity over points flagged in [inl], in coordinates centred on (ccx,ccy). */
    private fun lsq(n: Int, ccx: Float, ccy: Float): Boolean {
        var cnt = 0
        var mpx = 0.0
        var mpy = 0.0
        var mqx = 0.0
        var mqy = 0.0
        for (i in 0 until n) {
            if (!inl[i]) continue
            cnt++
            mpx += px[i] - ccx
            mpy += py[i] - ccy
            mqx += qx[i] - ccx
            mqy += qy[i] - ccy
        }
        if (cnt < 2) return false
        mpx /= cnt
        mpy /= cnt
        mqx /= cnt
        mqy /= cnt
        var num1 = 0.0
        var num2 = 0.0
        var den = 0.0
        for (i in 0 until n) {
            if (!inl[i]) continue
            val x = px[i] - ccx - mpx
            val y = py[i] - ccy - mpy
            val xx = qx[i] - ccx - mqx
            val yy = qy[i] - ccy - mqy
            num1 += x * xx + y * yy
            num2 += x * yy - y * xx
            den += x * x + y * y
        }
        if (den < 1e-6) return false
        fa = num1 / den
        fb = num2 / den
        ftx = mqx - (fa * mpx - fb * mpy)
        fty = mqy - (fb * mpx + fa * mpy)
        return !(fa.isNaN() || fb.isNaN() || ftx.isNaN() || fty.isNaN())
    }

    private fun fit(n: Int, w: Int, h: Int, minIn: Int): MotionResult? {
        val ccx = w * 0.5f
        val ccy = h * 0.5f
        val thr = config.inlierThreshold
        val thr2 = thr * thr
        val minSep = 0.15f * min(w, h)
        val minSep2 = minSep * minSep
        val s2lo = config.minScale * config.minScale
        val s2hi = config.maxScale * config.maxScale

        // RANSAC-lite: exhaustive over well-separated pairs.
        var bestCount = 0
        var bestRes = Float.MAX_VALUE
        var bestA = 0f
        var bestB = 0f
        var bestTx = 0f
        var bestTy = 0f
        for (i in 0 until n - 1) {
            val ix = px[i] - ccx
            val iy = py[i] - ccy
            val iqx = qx[i] - ccx
            val iqy = qy[i] - ccy
            for (j in i + 1 until n) {
                val vx = px[j] - px[i]
                val vy = py[j] - py[i]
                val d2 = vx * vx + vy * vy
                if (d2 < minSep2) continue
                val wx = qx[j] - qx[i]
                val wy = qy[j] - qy[i]
                val a = (vx * wx + vy * wy) / d2
                val b = (vx * wy - vy * wx) / d2
                val s2 = a * a + b * b
                if (s2 < s2lo || s2 > s2hi) continue
                val tx = iqx - (a * ix - b * iy)
                val ty = iqy - (b * ix + a * iy)
                var cnt = 0
                var res = 0f
                for (k in 0 until n) {
                    val x = px[k] - ccx
                    val y = py[k] - ccy
                    val ex = a * x - b * y + tx - (qx[k] - ccx)
                    val ey = b * x + a * y + ty - (qy[k] - ccy)
                    val e2 = ex * ex + ey * ey
                    if (e2 < thr2) {
                        cnt++
                        res += e2
                    }
                }
                if (cnt > bestCount || (cnt == bestCount && res < bestRes)) {
                    bestCount = cnt
                    bestRes = res
                    bestA = a
                    bestB = b
                    bestTx = tx
                    bestTy = ty
                }
            }
        }
        if (bestCount < minIn) return null

        // Refine: LS on inliers, re-classify, repeat.
        var a = bestA.toDouble()
        var b = bestB.toDouble()
        var tx = bestTx.toDouble()
        var ty = bestTy.toDouble()
        for (iter in 0 until 4) {
            var count = 0
            for (k in 0 until n) {
                val x = px[k] - ccx
                val y = py[k] - ccy
                val ex = a * x - b * y + tx - (qx[k] - ccx)
                val ey = b * x + a * y + ty - (qy[k] - ccy)
                inl[k] = ex * ex + ey * ey < thr2
                if (inl[k]) count++
            }
            if (count < minIn) return null
            if (!lsq(n, ccx, ccy)) return null
            val converged = abs(fa - a) + abs(fb - b) < 1e-7 && abs(ftx - tx) + abs(fty - ty) < 1e-4
            a = fa
            b = fb
            tx = ftx
            ty = fty
            if (converged) break
        }
        // Final statistics with the refined model.
        var count = 0
        var res2 = 0.0
        var sx = 0.0
        var sy = 0.0
        for (k in 0 until n) {
            val x = px[k] - ccx
            val y = py[k] - ccy
            val ex = a * x - b * y + tx - (qx[k] - ccx)
            val ey = b * x + a * y + ty - (qy[k] - ccy)
            val e2 = ex * ex + ey * ey
            inl[k] = e2 < thr2
            if (inl[k]) {
                count++
                res2 += e2
                sx += x
                sy += y
            }
        }
        if (count < minIn) return null
        // Spatial spread of inliers (conditioning of scale/rotation).
        val mx = sx / count
        val my = sy / count
        var spread = 0.0
        for (k in 0 until n) {
            if (!inl[k]) continue
            val x = px[k] - ccx - mx
            val y = py[k] - ccy - my
            spread += x * x + y * y
        }
        if (sqrt(spread / count) < config.minSpread * min(w, h)) return null
        val s2 = a * a + b * b
        if (s2 < s2lo || s2 > s2hi) return null

        // Back to raw pixel coordinates: x' = a(x-c) - b(y-c) + t + c.
        val rawTx = tx + ccx - a * ccx + b * ccy
        val rawTy = ty + ccy - b * ccx - a * ccy
        val rms = sqrt(res2 / count)
        val frac = count.toFloat() / n
        val cCount = min(1f, count / 16f)
        val cRes = 1f - 0.5f * min(1f, (rms / thr).toFloat())
        val conf = (frac * cCount * cRes).coerceIn(0f, 1f)
        val t = Similarity(a.toFloat(), b.toFloat(), rawTx.toFloat(), rawTy.toFloat())
        if (t.a.isNaN() || t.b.isNaN() || t.tx.isNaN() || t.ty.isNaN()) return null
        return MotionResult(t, conf, count)
    }

    private companion object {
        const val MAX_LEVELS = 5
    }
}
