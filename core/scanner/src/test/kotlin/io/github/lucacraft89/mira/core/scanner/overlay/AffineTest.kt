// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.overlay

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AffineTest {
    private fun assertPoint(expected: Point, actual: Point, eps: Float = 1e-4f) {
        assertEquals(expected.x, actual.x, eps)
        assertEquals(expected.y, actual.y, eps)
    }

    @Test fun composeAndInvertRoundTrip() {
        val m = Affine(0f, 1f, 5f, -1f, 0f, 9f) then Affine.scale(2f) then Affine(1f, 0f, -3f, 0f, 1f, 4f)
        val p = Point(7f, -2f)
        assertPoint(p, m.inverse()!!.map(m.map(p)))
        assertNull(Affine(1f, 2f, 0f, 2f, 4f, 0f).inverse())
    }

    @Test fun thenAppliesLeftToRight() {
        val shift = Affine(1f, 0f, 10f, 0f, 1f, 0f)
        val dbl = Affine.scale(2f)
        assertPoint(Point(22f, 0f), (shift then dbl).map(Point(1f, 0f))) // (1+10)*2
        assertPoint(Point(12f, 0f), (dbl then shift).map(Point(1f, 0f))) // 1*2+10
    }

    @Test fun fromMatrixValuesReadsRowMajorAffinePart() {
        val m = Affine.fromMatrixValues(floatArrayOf(2f, 0f, 5f, 0f, 3f, 7f, 0f, 0f, 1f))
        assertPoint(Point(9f, 13f), m.map(Point(2f, 2f)))
    }

    // ---- upright <-> buffer: crop 8 wide x 4 high at (10, 20) in sensor orientation --------------------------------

    private fun u2b(rot: Int) = UprightGeometry.uprightToBuffer(rot, 8, 4, 10, 20)

    @Test fun rotation0IsJustTheCropOffset() {
        assertPoint(Point(13f, 22f), u2b(0).map(Point(3f, 2f)))
    }

    @Test fun rotation90MapsUprightCornersToTheRightSensorCorners() {
        // Upright is 4 wide x 8 high. Clockwise 90: sensor top-left is the upright top-RIGHT.
        assertPoint(Point(10f, 20f), u2b(90).map(Point(4f, 0f)))
        // sensor bottom-left (0,4) is the upright top-LEFT
        assertPoint(Point(10f, 24f), u2b(90).map(Point(0f, 0f)))
        // sensor top-right (8,0) is the upright bottom-RIGHT
        assertPoint(Point(18f, 20f), u2b(90).map(Point(4f, 8f)))
    }

    @Test fun rotation180And270() {
        assertPoint(Point(18f, 24f), u2b(180).map(Point(0f, 0f)))
        assertPoint(Point(10f, 20f), u2b(180).map(Point(8f, 4f)))
        // 270: sensor top-left is the upright BOTTOM-left; upright is 4 x 8.
        assertPoint(Point(10f, 20f), u2b(270).map(Point(0f, 8f)))
        assertPoint(Point(18f, 20f), u2b(270).map(Point(0f, 0f)))
    }

    @Test fun everyRotationIsAnIsometry() {
        for (r in listOf(0, 90, 180, 270)) assertEquals(1f, u2b(r).scale, 1e-6f)
    }

    // ---- the whole chain -------------------------------------------------------------------------------------------

    @Test fun viewToPreviewBufferMatchesAHandComputedChain() {
        // Analysis: sensor == buffer (identity), rotation 90, crop 8x4 at (10,20); view is 2x the upright size.
        val view = UprightGeometry.viewToPreviewBuffer(
            viewPerUpright = 2f,
            uprightToAnalysisBuffer = u2b(90),
            analysisSensorToBuffer = Affine.IDENTITY,
            previewSensorToBuffer = Affine.scale(0.5f), // preview buffer is half the sensor resolution
        )!!
        // View (8, 0) -> upright (4, 0) -> buffer (10, 20) -> sensor (10, 20) -> preview (5, 10).
        assertPoint(Point(5f, 10f), view.map(Point(8f, 0f)))
        // View (0,0) -> upright (0,0) -> buffer (10,24) -> preview (5,12).
        assertPoint(Point(5f, 12f), view.map(Point(0f, 0f)))
    }

    @Test fun nonIdentityAnalysisSensorToBufferIsUndone() {
        val s2b = Affine(0.5f, 0f, 3f, 0f, 0.5f, 4f) // sensor -> analysis buffer
        val chain = UprightGeometry.viewToPreviewBuffer(1f, UprightGeometry.uprightToBuffer(0, 100, 100, 0, 0), s2b, Affine.IDENTITY)!!
        // A buffer point (13, 14) is sensor (20, 20); the preview buffer here equals sensor space.
        assertPoint(Point(20f, 20f), chain.map(Point(13f, 14f)))
        assertNotNull(chain)
    }

    @Test fun singularAnalysisTransformGivesNull() {
        assertNull(UprightGeometry.viewToPreviewBuffer(1f, Affine.IDENTITY, Affine(0f, 0f, 0f, 0f, 0f, 0f), Affine.IDENTITY))
    }

    @Test fun uprightToPreviewBufferEqualsTheViewPathWithUnitViewScale() {
        val upright = UprightGeometry.uprightToBuffer(90, 1280, 576, 0, 72)
        val analysis = Affine(0.5f, 0f, 3f, 0f, 0.5f, -2f)
        val preview = Affine(1.5f, 0f, -10f, 0f, 1.5f, 4f)
        val a = UprightGeometry.uprightToPreviewBuffer(upright, analysis, preview)!!
        val b = UprightGeometry.viewToPreviewBuffer(1f, upright, analysis, preview)!!
        val p = Point(123f, 456f)
        assertEquals(b.map(p).x, a.map(p).x, 1e-3f)
        assertEquals(b.map(p).y, a.map(p).y, 1e-3f)
    }
}
