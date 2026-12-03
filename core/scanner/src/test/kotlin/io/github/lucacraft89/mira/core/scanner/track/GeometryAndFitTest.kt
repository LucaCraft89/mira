// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class GeometryAndFitTest {
    private val t = Similarity.aboutPoint(100f, 50f, 0.1f, 1.05f, 7f, -3f)

    @Test fun composeAndInvert() {
        val p = Point(12f, 34f)
        val back = (t then t.inverse()).apply(p)
        assertEquals(p.x, back.x, 1e-3f); assertEquals(p.y, back.y, 1e-3f)
        val two = (t then t).apply(p)
        val seq = t.apply(t.apply(p))
        assertEquals(seq.x, two.x, 1e-3f); assertEquals(seq.y, two.y, 1e-3f)
    }

    @Test fun aboutPointKeepsThePivotUpToTheShift() {
        val c = t.apply(Point(100f, 50f))
        assertEquals(107f, c.x, 1e-3f); assertEquals(47f, c.y, 1e-3f)
        assertEquals(0.1f, t.rotation, 1e-5f); assertEquals(1.05f, t.scale, 1e-5f)
    }

    @Test fun fractionInterpolatesFromIdentity() {
        val p = Point(40f, -70f)
        assertEquals(p, t.fraction(0f).apply(p))
        assertEquals(t.apply(p), t.fraction(1f).apply(p))
        val half = Similarity(1f, 0f, 10f, -4f).fraction(0.5f)
        assertEquals(5f, half.tx, 0f); assertEquals(-2f, half.ty, 0f)
    }

    @Test fun rescaledExpressesTheSameMotionOnAFinerGrid() {
        val coarse = Point(10f, 20f)
        val fine = Point(30f, 60f)
        val movedCoarse = t.apply(coarse)
        val movedFine = t.rescaled(3f).apply(fine)
        assertEquals(movedCoarse.x * 3, movedFine.x, 1e-3f); assertEquals(movedCoarse.y * 3, movedFine.y, 1e-3f)
    }

    @Test fun quadHelpers() {
        val q = listOf(Point(0f, 0f), Point(10f, 0f), Point(10f, 10f), Point(0f, 10f))
        assertEquals(10f, Quads.side(q), 1e-4f)
        assertEquals(Point(5f, 5f), Quads.centroid(q))
        assertEquals(5f, Quads.centroidDistance(q, q.map { Point(it.x + 3, it.y + 4) }), 1e-4f)
    }

    @Test fun robustFitIgnoresOutliers() {
        val fit = SimilarityFit(40)
        val r = Random(1)
        repeat(40) { i ->
            val x = r.nextFloat() * 300
            val y = r.nextFloat() * 300
            fit.px[i] = x; fit.py[i] = y
            if (i % 4 == 0) { fit.qx[i] = x + 25f; fit.qy[i] = y - 30f } // a quarter move on their own
            else { fit.qx[i] = t.applyX(x, y) + (r.nextFloat() - 0.5f) * 0.4f; fit.qy[i] = t.applyY(x, y) + (r.nextFloat() - 0.5f) * 0.4f }
        }
        val res = fit.fit(40, 1f, 10, 45f, 24f)
        assertNotNull(res)
        assertEquals(30, res!!.inliers)
        val p = res.transform.apply(Point(150f, 150f))
        val want = t.apply(Point(150f, 150f))
        assertEquals(want.x, p.x, 0.2f); assertEquals(want.y, p.y, 0.2f)
    }

    @Test fun degenerateCorrespondencesAreRejected() {
        val fit = SimilarityFit(10)
        for (i in 0 until 10) { fit.px[i] = 5f + i * 0.1f; fit.py[i] = 5f; fit.qx[i] = fit.px[i] + 1; fit.qy[i] = 5f }
        assertNull(fit.fit(10, 1f, 6, 20f, 10f)) // all points clustered: scale/rotation unknowable
        assertNull(fit.fit(1, 1f, 1, 0f, 0f))
    }
}
