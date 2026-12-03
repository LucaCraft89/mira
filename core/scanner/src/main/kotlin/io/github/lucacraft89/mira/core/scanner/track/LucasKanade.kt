// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 2x2 box pyramid. Reuses its buffers; [build] copies the source so the caller may recycle it. */
class Pyramid(private val maxLevels: Int = 4) {
    var levels = 0
        private set
    val data = arrayOfNulls<ByteArray>(maxLevels)
    val ws = IntArray(maxLevels)
    val hs = IntArray(maxLevels)
    val width get() = ws[0]
    val height get() = hs[0]

    fun build(img: GrayImage) {
        var n = 1
        while (n < maxLevels && (min(img.width, img.height) shr n) >= MIN_TOP_EDGE) n++
        levels = n
        ws[0] = img.width
        hs[0] = img.height
        data[0] = copyInto(data[0], img.data, img.width * img.height)
        for (l in 1 until n) {
            val sw = ws[l - 1]
            val w = sw shr 1
            val h = hs[l - 1] shr 1
            ws[l] = w
            hs[l] = h
            val dst = data[l]?.takeIf { it.size >= w * h } ?: ByteArray(w * h).also { data[l] = it }
            val s = data[l - 1]!!
            for (y in 0 until h) {
                var i0 = 2 * y * sw
                var i1 = i0 + sw
                var o = y * w
                for (x in 0 until w) {
                    val v = (s[i0].toInt() and 0xFF) + (s[i0 + 1].toInt() and 0xFF) + (s[i1].toInt() and 0xFF) + (s[i1 + 1].toInt() and 0xFF)
                    dst[o++] = ((v + 2) shr 2).toByte()
                    i0 += 2
                    i1 += 2
                }
            }
        }
    }

    private fun copyInto(dst: ByteArray?, src: ByteArray, n: Int): ByteArray {
        val d = dst?.takeIf { it.size >= n } ?: ByteArray(n)
        System.arraycopy(src, 0, d, 0, n)
        return d
    }

    companion object {
        const val MIN_TOP_EDGE = 20
    }
}

/**
 * Pyramidal Lucas-Kanade for one point (translation), shared by the global and the per-code tracker.
 *
 * Inverse-compositional flavour: gradients and the 2x2 normal matrix come from the *template* (previous frame), so
 * each level inverts one matrix; the error is mean-compensated (robust to exposure changes). Results go to [dx], [dy]
 * (level-0 pixels). Not thread safe, allocation free.
 */
class LucasKanade(private val maxRadius: Int = 6, private val maxIterations: Int = 8) {
    private val side = 2 * maxRadius + 3
    private val tmpl = FloatArray(side * side)
    private val gxs = FloatArray(side * side)
    private val gys = FloatArray(side * side)
    private var sxx = 0f
    private var sxy = 0f
    private var syy = 0f
    private var tVar = 0f
    private var gSumX = 0f
    private var gSumY = 0f

    var dx = 0f
        private set
    var dy = 0f
        private set

    /**
     * Per-pixel Shi-Tomasi min eigenvalue of the patch at integer pixel ([x], [y]) on [level]: texture strength.
     * Integer positions need no interpolation, which makes scoring many candidates cheap. Patches touching the
     * border score 0.
     */
    fun cornerScore(p: Pyramid, level: Int, x: Int, y: Int, radius: Int): Float {
        val d = p.data[level]!!
        val w = p.ws[level]
        val h = p.hs[level]
        if (x - radius < 1 || y - radius < 1 || x + radius > w - 2 || y + radius > h - 2) return 0f
        var axx = 0; var axy = 0; var ayy = 0
        for (yy in y - radius..y + radius) {
            var i = yy * w + x - radius
            for (xx in 0..2 * radius) {
                val gx = (d[i + 1].toInt() and 0xFF) - (d[i - 1].toInt() and 0xFF)
                val gy = (d[i + w].toInt() and 0xFF) - (d[i - w].toInt() and 0xFF)
                axx += gx * gx; axy += gx * gy; ayy += gy * gy
                i++
            }
        }
        // Central differences are 2x the gradient: divide the moments by 4 to match [track]'s units.
        val xx = axx / 4f; val xy = axy / 4f; val yy = ayy / 4f
        val tr = xx + yy
        val e = 0.5f * (tr - sqrt(max(0f, tr * tr - 4f * (xx * yy - xy * xy))))
        return e / ((2 * radius + 1) * (2 * radius + 1))
    }

    /**
     * Tracks the patch around ([x], [y]) of [prev] (level-0 px) into [cur], starting from a displacement
     * ([gx], [gy]) and searching from [topLevel] down to 0.
     *
     * @return false for flat patches, divergence, leaving the image, or a poor final match
     */
    fun track(
        prev: Pyramid, cur: Pyramid, x: Float, y: Float, gx: Float, gy: Float,
        radius: Int, topLevel: Int, minTexture: Float, maxResidualRatio: Float = 0.5f,
    ): Boolean {
        require(radius in 1..maxRadius) { "radius" }
        val pixels = (2 * radius + 1) * (2 * radius + 1)
        val top = min(topLevel, min(prev.levels, cur.levels) - 1)
        prepare(prev, 0, x, y, radius)
        if (minEig() / pixels < minTexture || tVar < 1f) return false

        var ddx = gx / (1 shl top)
        var ddy = gy / (1 shl top)
        for (l in top downTo 0) {
            val k = 1f / (1 shl l)
            val lx = x * k
            val ly = y * k
            prepare(prev, l, lx, ly, radius)
            val det = sxx * syy - sxy * sxy
            if (minEig() / pixels >= 0.5f && det > 1e-3f) {
                val cd = cur.data[l]!!
                val cw = cur.ws[l]
                val ch = cur.hs[l]
                val lim = radius.toFloat()
                for (it in 0 until maxIterations) {
                    var bx = 0f
                    var by = 0f
                    var se = 0f
                    fillWindow(cd, cw, ch, lx + ddx - radius, ly + ddy - radius, 2 * radius + 1, win, side + 1)
                    for (j in 0..2 * radius) {
                        var kk = (j + 1) * side + 1
                        for (i in 0..2 * radius) {
                            val e = win[kk] - tmpl[kk]
                            bx += gxs[kk] * e
                            by += gys[kk] * e
                            se += e
                            kk++
                        }
                    }
                    val mean = se / pixels
                    bx -= mean * gSumX
                    by -= mean * gSumY
                    val sx = -(syy * bx - sxy * by) / det
                    val sy = -(sxx * by - sxy * bx) / det
                    if (!sx.isFinite() || !sy.isFinite()) return false
                    ddx += sx.coerceIn(-lim, lim)
                    ddy += sy.coerceIn(-lim, lim)
                    if (sx * sx + sy * sy < 1e-3f) break // ~0.03 px
                }
            }
            if (l > 0) {
                ddx *= 2f
                ddy *= 2f
            }
        }
        val fx = x + ddx
        val fy = y + ddy
        if (fx < 0f || fy < 0f || fx > cur.width - 1f || fy > cur.height - 1f) return false
        // Final match quality at level 0 (residual energy after removing a brightness offset).
        prepare(prev, 0, x, y, radius)
        fillWindow(cur.data[0]!!, cur.ws[0], cur.hs[0], fx - radius, fy - radius, 2 * radius + 1, win, side + 1)
        var se = 0f
        var se2 = 0f
        for (j in 0..2 * radius) {
            var kk = (j + 1) * side + 1
            for (i in 0..2 * radius) {
                val e = win[kk] - tmpl[kk]
                se += e
                se2 += e * e
                kk++
            }
        }
        if (!(se2 - se * se / pixels <= maxResidualRatio * tVar)) return false
        dx = ddx
        dy = ddy
        return true
    }

    private fun minEig(): Float {
        val tr = sxx + syy
        val det = sxx * syy - sxy * sxy
        return 0.5f * (tr - sqrt(max(0f, tr * tr - 4f * det)))
    }

    /** Samples the template (with a 1 px margin) and derives gradients, normal matrix and variance energy. */
    private fun prepare(p: Pyramid, level: Int, cx: Float, cy: Float, r: Int) {
        val d = p.data[level]!!
        val w = p.ws[level]
        val h = p.hs[level]
        val m = 2 * r + 1
        fillWindow(d, w, h, cx - (r + 1), cy - (r + 1), m + 2, tmpl, 0)
        var axx = 0f; var axy = 0f; var ayy = 0f
        var sgx = 0f; var sgy = 0f; var sm = 0f; var sm2 = 0f
        for (j in 1..m) {
            for (i in 1..m) {
                val k = j * side + i
                val gx = 0.5f * (tmpl[k + 1] - tmpl[k - 1])
                val gy = 0.5f * (tmpl[k + side] - tmpl[k - side])
                gxs[k] = gx
                gys[k] = gy
                axx += gx * gx; axy += gx * gy; ayy += gy * gy
                sgx += gx; sgy += gy
                val t = tmpl[k]
                sm += t; sm2 += t * t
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

    private val win = FloatArray(side * side)

    /**
     * Bilinear samples of the [m] x [m] window whose top-left sample is at ([left], [top]) into [out] (row stride
     * [side], starting at [offset]). Every sample of a window shares the same sub-pixel phase, so inside the image the
     * weights are computed once; windows touching the border fall back to clamped sampling.
     */
    private fun fillWindow(d: ByteArray, w: Int, h: Int, left: Float, top: Float, m: Int, out: FloatArray, offset: Int) {
        val x0 = kotlin.math.floor(left).toInt()
        val y0 = kotlin.math.floor(top).toInt()
        if (x0 < 0 || y0 < 0 || x0 + m >= w || y0 + m >= h) {
            for (j in 0 until m) for (i in 0 until m) out[offset + j * side + i] = sample(d, w, h, left + i, top + j)
            return
        }
        val fx = left - x0
        val fy = top - y0
        val w00 = (1 - fx) * (1 - fy)
        val w01 = fx * (1 - fy)
        val w10 = (1 - fx) * fy
        val w11 = fx * fy
        for (j in 0 until m) {
            var i0 = (y0 + j) * w + x0
            var o = offset + j * side
            var a = (d[i0].toInt() and 0xFF).toFloat()
            var c = (d[i0 + w].toInt() and 0xFF).toFloat()
            for (i in 0 until m) {
                val b = (d[i0 + 1].toInt() and 0xFF).toFloat()
                val e = (d[i0 + w + 1].toInt() and 0xFF).toFloat()
                out[o++] = a * w00 + b * w01 + c * w10 + e * w11
                a = b
                c = e
                i0++
            }
        }
    }

    private fun sample(d: ByteArray, w: Int, h: Int, x: Float, y: Float): Float {
        val xx = x.coerceIn(0f, w - 1.001f)
        val yy = y.coerceIn(0f, h - 1.001f)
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
        return top + (c + (e - c) * fx - top) * fy
    }
}
