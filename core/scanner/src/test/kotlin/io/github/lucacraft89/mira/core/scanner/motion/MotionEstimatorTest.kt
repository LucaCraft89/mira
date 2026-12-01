// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val W = 480
private const val H = 270
private const val SRC_W = 640
private const val SRC_H = 400
private const val OFF_X = 80f
private const val OFF_Y = 65f

/** Large float source texture; frames are bilinear crops/warps of it. */
private class Source(val data: FloatArray, val w: Int, val h: Int) {
    fun at(x: Float, y: Float): Float {
        val xx = x.coerceIn(0f, w - 1.001f)
        val yy = y.coerceIn(0f, h - 1.001f)
        val x0 = floor(xx).toInt()
        val y0 = floor(yy).toInt()
        val fx = xx - x0
        val fy = yy - y0
        val i = y0 * w + x0
        val t = data[i] + (data[i + 1] - data[i]) * fx
        val b = data[i + w] + (data[i + w + 1] - data[i + w]) * fx
        return t + (b - t) * fy
    }
}

private fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
    val tmp = FloatArray(src.size)
    val out = FloatArray(src.size)
    for (y in 0 until h) for (x in 0 until w) {
        var s = 0f
        for (k in -r..r) s += src[y * w + (x + k).coerceIn(0, w - 1)]
        tmp[y * w + x] = s / (2 * r + 1)
    }
    for (y in 0 until h) for (x in 0 until w) {
        var s = 0f
        for (k in -r..r) s += tmp[(y + k).coerceIn(0, h - 1) * w + x]
        out[y * w + x] = s / (2 * r + 1)
    }
    return out
}

private fun smoothedNoise(seed: Long): Source {
    val rnd = Random(seed)
    var f = FloatArray(SRC_W * SRC_H) { rnd.nextFloat() - 0.5f }
    repeat(3) { f = boxBlur(f, SRC_W, SRC_H, 2) }
    var s2 = 0.0
    for (v in f) s2 += v * v
    val std = Math.sqrt(s2 / f.size).toFloat()
    for (i in f.indices) f[i] = 128f + 40f * f[i] / std
    return Source(f, SRC_W, SRC_H)
}

/** Printed-QR-like pattern: random dark/light 6px modules with finder squares on grey, lightly blurred. */
private fun qrLike(seed: Long): Source {
    val rnd = Random(seed)
    val f = FloatArray(SRC_W * SRC_H) { 150f }
    val mod = 6
    // several "codes" scattered over the source so every grid cell sees structure
    for (cy0 in 0 until SRC_H step 100) for (cx0 in 0 until SRC_W step 100) {
        for (my in 0 until 14) for (mx in 0 until 14) {
            val dark = rnd.nextBoolean()
            val v = if (dark) 30f else 225f
            for (y in 0 until mod) for (x in 0 until mod) {
                val X = cx0 + 6 + mx * mod + x
                val Y = cy0 + 6 + my * mod + y
                if (X < SRC_W && Y < SRC_H) f[Y * SRC_W + X] = v
            }
        }
    }
    val g = boxBlur(f, SRC_W, SRC_H, 1)
    return Source(g, SRC_W, SRC_H)
}

private fun toGray(f: (Int, Int) -> Float, noise: Float = 0f, rnd: Random? = null): GrayImage {
    val d = ByteArray(W * H)
    for (y in 0 until H) for (x in 0 until W) {
        var v = f(x, y)
        if (noise > 0f && rnd != null) v += (rnd.nextGaussian() * noise).toFloat()
        d[y * W + x] = Math.round(v).coerceIn(0, 255).toByte()
    }
    return GrayImage(d, W, H)
}

private fun frame0(src: Source, noise: Float = 0f, rnd: Random? = null) =
    toGray({ x, y -> src.at(x + OFF_X, y + OFF_Y) }, noise, rnd)

/** cur(T p) = prev(p). */
private fun warped(
    src: Source,
    t: Similarity,
    noise: Float = 0f,
    rnd: Random? = null,
    fg: ((Int, Int) -> Float?)? = null,
): GrayImage {
    val inv = t.inverse()
    return toGray(
        { x, y ->
            fg?.invoke(x, y) ?: src.at(inv.applyX(x.toFloat(), y.toFloat()) + OFF_X, inv.applyY(x.toFloat(), y.toFloat()) + OFF_Y)
        },
        noise, rnd,
    )
}

/** Similarity rotating/scaling about the image centre, then translating. */
private fun makeT(scale: Float, rotDeg: Float, tx: Float, ty: Float): Similarity {
    val r = (rotDeg * PI / 180.0).toFloat()
    val a = scale * cos(r)
    val b = scale * sin(r)
    val cx = W / 2f
    val cy = H / 2f
    return Similarity(a, b, cx - (a * cx - b * cy) + tx, cy - (b * cx + a * cy) + ty)
}

class MotionEstimatorTest {

    private val noiseSrc = smoothedNoise(1234)
    private val qrSrc = qrLike(77)

    private fun checkRecovered(
        truth: Similarity,
        got: MotionResult?,
        txTol: Float = 0.5f,
        scaleTol: Float = 0.005f,
        rotTolDeg: Float = 0.3f,
    ) {
        assertNotNull("motion not estimated for $truth", got)
        got!!
        // Compare displacement of points across the frame (covers a,b,tx,ty consistently).
        for ((x, y) in listOf(0f to 0f, W.toFloat() to 0f, 0f to H.toFloat(), W / 2f to H / 2f)) {
            val ex = got.transform.applyX(x, y) - truth.applyX(x, y)
            val ey = got.transform.applyY(x, y) - truth.applyY(x, y)
            assertTrue("point ($x,$y) error ($ex,$ey) truth=$truth got=${got.transform}", abs(ex) < 1.5f && abs(ey) < 1.5f)
        }
        val tcx = truth.applyX(W / 2f, H / 2f) - W / 2f
        val gcx = got.transform.applyX(W / 2f, H / 2f) - W / 2f
        val tcy = truth.applyY(W / 2f, H / 2f) - H / 2f
        val gcy = got.transform.applyY(W / 2f, H / 2f) - H / 2f
        assertEquals("centre tx", tcx, gcx, txTol)
        assertEquals("centre ty", tcy, gcy, txTol)
        assertEquals("scale", truth.scale, got.transform.scale, scaleTol * truth.scale)
        val dRot = Math.toDegrees((got.transform.rotation - truth.rotation).toDouble())
        assertTrue("rotation error $dRot", abs(dRot) < rotTolDeg)
    }

    @Test fun identity() {
        val a = frame0(noiseSrc)
        val r = MotionEstimator().estimate(a, frame0(noiseSrc))
        checkRecovered(Similarity.IDENTITY, r, 0.05f, 0.001f, 0.05f)
        assertTrue(r!!.confidence > 0.8f)
    }

    @Test fun pureTranslations() {
        val prev = frame0(noiseSrc)
        val est = MotionEstimator()
        for ((tx, ty) in listOf(15f to 0f, -15f to 7f, 3f to -15f, 12.5f to 9.25f, -8f to -13f)) {
            val t = makeT(1f, 0f, tx, ty)
            checkRecovered(t, est.estimate(prev, warped(noiseSrc, t)), 0.3f)
        }
    }

    @Test fun subPixelTranslation() {
        val prev = frame0(noiseSrc)
        for ((tx, ty) in listOf(0.3f to -0.2f, 0.5f to 0.5f, -1.37f to 0.81f, 2.1f to 0.05f)) {
            val t = makeT(1f, 0f, tx, ty)
            checkRecovered(t, MotionEstimator().estimate(prev, warped(noiseSrc, t)), 0.15f)
        }
    }

    @Test fun scaleOnly() {
        val prev = frame0(noiseSrc)
        for (s in listOf(0.95f, 0.98f, 1.03f, 1.08f)) {
            val t = makeT(s, 0f, 0f, 0f)
            checkRecovered(t, MotionEstimator().estimate(prev, warped(noiseSrc, t)))
        }
    }

    @Test fun rotationOnly() {
        val prev = frame0(noiseSrc)
        for (d in listOf(-6f, -2.5f, 1f, 4f, 6f)) {
            val t = makeT(1f, d, 0f, 0f)
            checkRecovered(t, MotionEstimator().estimate(prev, warped(noiseSrc, t)))
        }
    }

    @Test fun combinedMotion() {
        val prev = frame0(noiseSrc)
        val cases = listOf(
            makeT(1.05f, 5f, 12f, -9f),
            makeT(0.95f, -6f, -14f, 10f),
            makeT(1.08f, -3f, 6f, 15f),
            makeT(0.97f, 2f, -15f, -15f),
        )
        for (t in cases) checkRecovered(t, MotionEstimator().estimate(prev, warped(noiseSrc, t)))
    }

    @Test fun qrLikePatternCombined() {
        val prev = frame0(qrSrc)
        val t = makeT(1.04f, 3.5f, -10f, 6.5f)
        checkRecovered(t, MotionEstimator().estimate(prev, warped(qrSrc, t)))
    }

    @Test fun gaussianNoiseRobust() {
        val rnd = Random(5)
        val prev = frame0(noiseSrc, 6f, rnd)
        for (t in listOf(makeT(1.03f, 3f, 9f, -6f), makeT(0.96f, -4f, -12f, 8f), makeT(1f, 0f, 0.7f, 0.4f))) {
            val r = MotionEstimator().estimate(prev, warped(noiseSrc, t, 6f, rnd))
            checkRecovered(t, r, 0.5f)
        }
    }

    @Test fun movingForegroundObjectIsRejected() {
        val prev = frame0(noiseSrc)
        val t = makeT(1.02f, 2f, 8f, -5f)
        val inv = t.inverse()
        // Rectangle (~12% of frame) whose content moves independently by an extra (+14,+9).
        val fg: (Int, Int) -> Float? = { x, y ->
            if (x in 120..300 && y in 80..170) {
                noiseSrc.at(inv.applyX(x - 14f, y - 9f) + OFF_X + 30f, inv.applyY(x - 14f, y - 9f) + OFF_Y + 20f)
            } else null
        }
        val cur = warped(noiseSrc, t, fg = fg)
        val r = MotionEstimator().estimate(prev, cur)
        checkRecovered(t, r)
    }

    @Test fun brightnessChangeTolerated() {
        val prev = frame0(noiseSrc)
        val t = makeT(1f, 1f, 6f, 3f)
        val cur = warped(noiseSrc, t)
        val bright = GrayImage(ByteArray(cur.data.size) { ((cur.data[it].toInt() and 0xFF) + 25).coerceAtMost(255).toByte() }, W, H)
        checkRecovered(t, MotionEstimator().estimate(prev, bright), 0.4f)
    }

    @Test fun flatImageReturnsNull() {
        val flat = GrayImage(ByteArray(W * H) { 200.toByte() }, W, H)
        assertNull(MotionEstimator().estimate(flat, flat))
        val rnd = Random(3)
        val noisyFlat1 = toGray({ _, _ -> 200f }, 6f, rnd)
        val noisyFlat2 = toGray({ _, _ -> 200f }, 6f, rnd)
        val r = MotionEstimator().estimate(noisyFlat1, noisyFlat2)
        assertTrue("noise-only frames must not give confident motion", r == null || r.confidence < 0.3f)
    }

    @Test fun smoothGradientOnlyReturnsNull() {
        val g = toGray({ x, y -> 60f + 0.2f * x + 0.1f * y }) // weak plane: pure aperture problem / low energy
        assertNull(MotionEstimator().estimate(g, g))
    }

    @Test fun unrelatedImagesRejected() {
        val a = frame0(noiseSrc)
        val b = frame0(smoothedNoise(999))
        val r = MotionEstimator().estimate(a, b)
        assertTrue("unrelated frames gave $r", r == null || r.confidence < 0.3f)
    }

    @Test fun sizeMismatchAndTinyImagesReturnNull() {
        val a = frame0(noiseSrc)
        val small = GrayImage(ByteArray(100 * 100), 100, 100)
        assertNull(MotionEstimator().estimate(a, small))
        val tiny = GrayImage(ByteArray(16 * 16) { (it * 37).toByte() }, 16, 16)
        assertNull(MotionEstimator().estimate(tiny, tiny))
    }

    @Test fun borderMotionDoesNotCrashAndStaysAccurate() {
        // Large motion pushing content out of frame at the edges; patches near border are dropped.
        val prev = frame0(noiseSrc)
        for (t in listOf(makeT(1f, 0f, 40f, 0f), makeT(1.08f, 6f, -30f, 25f))) {
            val r = MotionEstimator().estimate(prev, warped(noiseSrc, t))
            if (r != null) checkRecovered(t, r, 0.7f, 0.01f, 0.5f)
        }
    }

    @Test fun cachedFrameApiMatchesTwoFrameApiAndSurvivesBufferReuse() {
        val est = MotionEstimator()
        val buf = ByteArray(W * H)
        val f0 = frame0(noiseSrc)
        System.arraycopy(f0.data, 0, buf, 0, buf.size)
        assertNull(est.estimate(GrayImage(buf, W, H)))
        val t = makeT(1.02f, 1.5f, 7f, -4f)
        val f1 = warped(noiseSrc, t)
        System.arraycopy(f1.data, 0, buf, 0, buf.size) // caller overwrites its buffer
        val r1 = est.estimate(GrayImage(buf, W, H))
        checkRecovered(t, r1)
        val ref = MotionEstimator().estimate(f0, f1)!!
        assertEquals(ref.transform.tx, r1!!.transform.tx, 1e-3f)
        // Chain a second step; then reset forgets state.
        val t2 = makeT(1f, 0f, -5f, 5f)
        val f2 = warped(noiseSrc, t, rnd = null).let { prev -> warpImage(prev, t2) }
        val r2 = est.estimate(f2)
        assertNotNull(r2)
        est.reset()
        assertNull(est.estimate(f2))
    }

    /** Warps an already rendered frame (used for chaining). */
    private fun warpImage(img: GrayImage, t: Similarity): GrayImage {
        val inv = t.inverse()
        val s = Source(FloatArray(W * H) { (img.data[it].toInt() and 0xFF).toFloat() }, W, H)
        return toGray({ x, y -> s.at(inv.applyX(x.toFloat(), y.toFloat()), inv.applyY(x.toFloat(), y.toFloat())) })
    }

    @Test fun sequenceComposesToTotalMotion() {
        // frame_k = src warped by T_k; chained per-frame estimates should compose to T_k.
        val est = MotionEstimator()
        var acc = Similarity.IDENTITY
        val steps = (1..8).map { makeT(1.004f, 0.4f, 2.5f, -1.5f) }
        var truth = Similarity.IDENTITY
        est.estimate(frame0(noiseSrc))
        for (s in steps) {
            truth = truth then s
            val r = est.estimate(warped(noiseSrc, truth))
            assertNotNull(r)
            acc = acc then r!!.transform
        }
        for ((x, y) in listOf(100f to 50f, 400f to 200f)) {
            assertEquals(truth.applyX(x, y), acc.applyX(x, y), 3f)
            assertEquals(truth.applyY(x, y), acc.applyY(x, y), 3f)
        }
    }

    @Test fun timingIsReasonable() {
        val prev = frame0(noiseSrc)
        val cur = warped(noiseSrc, makeT(1.02f, 2f, 8f, -5f))
        val est = MotionEstimator()
        repeat(30) { est.estimate(prev, cur) }
        val n = 100
        val t0 = System.nanoTime()
        repeat(n) { assertNotNull(est.estimate(prev, cur)) }
        val ms = (System.nanoTime() - t0) / 1e6 / n
        println("MotionEstimator: %.2f ms per estimate (480x270)".format(ms))
        assertTrue("too slow: $ms ms", ms < 10.0)
    }
}

class SimilarityTest {
    private val t1 = Similarity.fromScaleRotation(1.1f, 0.2f, 5f, -3f)
    private val t2 = Similarity.fromScaleRotation(0.9f, -0.5f, -2f, 8f)

    @Test fun identityIsNeutral() {
        val (x, y) = Similarity.IDENTITY.apply(3f, 4f)
        assertEquals(3f, x, 0f)
        assertEquals(4f, y, 0f)
    }

    @Test fun thenAppliesInOrder() {
        val (x1, y1) = t1.apply(10f, 20f)
        val (x2, y2) = t2.apply(x1, y1)
        val (cx, cy) = (t1 then t2).apply(10f, 20f)
        assertEquals(x2, cx, 1e-4f)
        assertEquals(y2, cy, 1e-4f)
    }

    @Test fun inverseRoundTrips() {
        val id = t1 then t1.inverse()
        assertEquals(1f, id.a, 1e-5f)
        assertEquals(0f, id.b, 1e-5f)
        assertEquals(0f, id.tx, 1e-4f)
        assertEquals(0f, id.ty, 1e-4f)
        val (x, y) = t2.apply(7f, 9f)
        val (bx, by) = t2.inverse().apply(x, y)
        assertEquals(7f, bx, 1e-4f)
        assertEquals(9f, by, 1e-4f)
    }

    @Test fun scaleAndRotation() {
        assertEquals(1.1f, t1.scale, 1e-5f)
        assertEquals(0.2f, t1.rotation, 1e-5f)
    }

    @Test fun associative() {
        val t3 = Similarity.fromScaleRotation(1.02f, 0.1f, 1f, 1f)
        val l = (t1 then t2) then t3
        val r = t1 then (t2 then t3)
        assertEquals(l.a, r.a, 1e-5f)
        assertEquals(l.tx, r.tx, 1e-3f)
        assertEquals(l.ty, r.ty, 1e-3f)
    }
}
