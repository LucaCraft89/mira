// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import io.github.lucacraft89.mira.core.scanner.sim.Texture
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionEstimatorsTest {
    private val texture = Texture(512, seed = 5)

    /** Renders the texture seen through [s] (image px -> texture px is s^-1). [patch] overrides a region. */
    private fun render(s: Similarity, w: Int = 240, h: Int = 400, patch: ((Float, Float) -> Int?)? = null): Pyramid {
        val inv = s.inverse()
        val d = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val tx = inv.applyX(x + 0.5f, y + 0.5f)
            val ty = inv.applyY(x + 0.5f, y + 0.5f)
            d[y * w + x] = (patch?.invoke(tx, ty) ?: texture.sample(tx.toDouble() + 100, ty.toDouble() + 100)).toByte()
        }
        return Pyramid().also { it.build(GrayImage(d, w, h)) }
    }

    private fun assertMaps(want: Similarity, got: Similarity, at: Point, tol: Float) {
        assertEquals(want.applyX(at.x, at.y), got.applyX(at.x, at.y), tol)
        assertEquals(want.applyY(at.x, at.y), got.applyY(at.x, at.y), tol)
    }

    @Test fun lucasKanadeFindsASubPixelShiftAndRejectsFlatPatches() {
        val a = render(Similarity.IDENTITY)
        val b = render(Similarity(1f, 0f, 3.4f, -2.2f))
        val lk = LucasKanade()
        // The most textured point of a neighbourhood (what GlobalMotion does per grid cell).
        var best = 0f
        var bx = 0
        var by = 0
        for (y in 150..250 step 5) for (x in 70..170 step 5) {
            val s = lk.cornerScore(a, 0, x, y, 5)
            if (s > best) { best = s; bx = x; by = y }
        }
        assertTrue(best > 5f)
        assertTrue(lk.track(a, b, bx.toFloat(), by.toFloat(), 0f, 0f, 5, 3, 5f))
        assertEquals(3.4f, lk.dx, 0.1f); assertEquals(-2.2f, lk.dy, 0.1f)
        val flat = Pyramid().also { it.build(GrayImage(ByteArray(240 * 400) { 90 }, 240, 400)) }
        assertFalse(lk.track(flat, flat, 120f, 200f, 0f, 0f, 5, 3, 5f))
    }

    @Test fun globalMotionRecoversShiftRotationAndScale() {
        val a = render(Similarity.IDENTITY)
        val m = Similarity.aboutPoint(120f, 200f, 0.03f, 1.02f, 9f, -6f)
        val r = GlobalMotion().estimate(a, render(m), null)
        assertNotNull(r)
        for (p in listOf(Point(20f, 20f), Point(220f, 380f), Point(120f, 200f))) assertMaps(m, r!!.transform, p, 0.3f)
        assertTrue(r!!.confidence > 0.6f)
    }

    @Test fun aLargeJumpNeedsAPriorAndThenSucceeds() {
        val a = render(Similarity.IDENTITY)
        val m = Similarity(1f, 0f, 70f, 0f)
        val b = render(m)
        val withPrior = GlobalMotion().estimate(a, b, Similarity(1f, 0f, 64f, 2f))
        assertNotNull(withPrior)
        assertMaps(m, withPrior!!.transform, Point(120f, 200f), 0.3f)
    }

    @Test fun featurelessFramesGiveNoMotion() {
        val flat = Pyramid().also { it.build(GrayImage(ByteArray(240 * 400) { 128.toByte() }, 240, 400)) }
        assertNull(GlobalMotion().estimate(flat, flat, null))
    }

    @Test fun aCodeMovingOnItsOwnIsMeasuredRelativeToTheBackground() {
        // Background still; a 60 px checkered "code" at (90..150, 170..230) moves by (4, -3).
        fun code(dx: Float, dy: Float): (Float, Float) -> Int? = { x, y ->
            val u = x - 90 - dx
            val v = y - 170 - dy
            if (u in 0f..60f && v in 0f..60f) (if (((u / 6).toInt() + (v / 6).toInt() * 3 + (u * v / 97).toInt()) % 2 == 0) 20 else 230) else null
        }
        val a = render(Similarity.IDENTITY, patch = code(0f, 0f))
        val b = render(Similarity.IDENTITY, patch = code(4f, -3f))
        val quad = listOf(Point(90f, 170f), Point(150f, 170f), Point(150f, 230f), Point(90f, 230f))
        val lm = QuadRefiner().measure(a, b, quad, Similarity.IDENTITY, Similarity.IDENTITY)
        assertNotNull(lm)
        assertEquals(4f, lm!!.relX, 0.3f); assertEquals(-3f, lm.relY, 0.3f)
        val still = QuadRefiner().measure(a, a, quad, Similarity.IDENTITY, Similarity.IDENTITY)!!
        assertEquals(0f, still.relX, 0.05f); assertEquals(0f, still.relY, 0.05f)
        assertNull(QuadRefiner().measure(a, b, quad.map { Point(it.x / 10, it.y / 10) }, Similarity.IDENTITY, Similarity.IDENTITY))
    }
}
