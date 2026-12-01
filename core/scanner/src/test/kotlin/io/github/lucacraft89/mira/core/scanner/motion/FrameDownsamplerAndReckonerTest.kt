// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameDownsamplerAndReckonerTest {
    /** 8x4 plane where pixel value encodes position: v = y*16 + x. Stride 10 to exercise padding. */
    private val w = 8
    private val h = 4
    private val stride = 10
    private val plane = ByteArray(stride * h).also { p ->
        for (y in 0 until h) for (x in 0 until w) p[y * stride + x] = (y * 16 + x).toByte()
    }

    private fun px(img: GrayImage, x: Int, y: Int) = img.data[y * img.width + x].toInt() and 0xFF

    @Test fun factorOneRotation0IsACrop() {
        val img = FrameDownsampler.downsample(plane, stride, 2, 1, 4, 2, 0, 1)
        assertEquals(4, img.width); assertEquals(2, img.height)
        assertEquals(1 * 16 + 2, px(img, 0, 0))
        assertEquals(2 * 16 + 5, px(img, 3, 1))
    }

    @Test fun rotation90MakesTheSensorImageUprightClockwise() {
        val img = FrameDownsampler.downsample(plane, stride, 0, 0, w, h, 90, 1)
        assertEquals(4, img.width); assertEquals(8, img.height)
        // Clockwise 90: sensor top-left (0,0) ends up top-right of the upright image; bottom-left (0,3) top-left.
        assertEquals(0, px(img, 3, 0))
        assertEquals(3 * 16, px(img, 0, 0))
        assertEquals(0 * 16 + 7, px(img, 3, 7)) // sensor top-right -> bottom-right
    }

    @Test fun rotation180AndOutputSizeAtFactor2() {
        val img = FrameDownsampler.downsample(plane, stride, 0, 0, w, h, 180, 1)
        assertEquals(3 * 16 + 7, px(img, 0, 0))
        val small = FrameDownsampler.downsample(plane, stride, 0, 0, w, h, 0, 2)
        assertEquals(4, small.width); assertEquals(2, small.height)
        assertEquals(2 to 1, FrameDownsampler.uprightSize(4, 8, 90, 4))
    }

    @Test fun reckonerCarriesADecodedQuadThroughMotionSinceCapture() {
        val r = DeadReckoner(factor = 4)
        val quad = listOf(Point(100f, 100f), Point(200f, 100f), Point(200f, 200f), Point(100f, 200f))
        val token = r.markDecodeStart()
        // The camera moves 2px (downsampled) right on each of 3 frames while the decode runs.
        repeat(3) { r.onMotion(Similarity(1f, 0f, 2f, 0f), 10L * it) }
        val out = r.onDecoded(token, mapOf("A" to quad), 40)
        assertEquals(100f + 3 * 2 * 4, out.getValue("A")[0].x, 1e-3f) // 3 frames * 2px * factor 4
        assertEquals(100f, out.getValue("A")[0].y, 1e-3f)
        // Subsequent frames keep dragging it along.
        val next = r.onMotion(Similarity(1f, 0f, 0f, 1f), 50)
        assertEquals(100f + 24f + 4f, next.getValue("A")[0].y + 24f, 1e-3f)
    }

    @Test fun scaleMotionScalesQuadAboutTheOrigin() {
        val r = DeadReckoner(factor = 2)
        r.onDecoded(r.markDecodeStart(), mapOf("A" to listOf(Point(10f, 10f), Point(20f, 10f), Point(20f, 20f), Point(10f, 20f))), 0)
        val out = r.onMotion(Similarity(2f, 0f, 0f, 0f), 10)
        assertEquals(20f, out.getValue("A")[0].x, 1e-3f)
        assertEquals(40f, out.getValue("A")[2].y, 1e-3f)
    }

    @Test fun unknownMotionHoldsAndStaleQuadsAreDropped() {
        val r = DeadReckoner(factor = 4, maxAgeMs = 500)
        r.onDecoded(r.markDecodeStart(), mapOf("A" to listOf(Point(1f, 1f), Point(2f, 1f), Point(2f, 2f), Point(1f, 2f))), 0)
        assertEquals(1f, r.onMotion(null, 100).getValue("A")[0].x, 0f)
        assertTrue(r.onMotion(null, 600).isEmpty())
    }

    @Test fun aRefreshReplacesTheDeadReckonedPosition() {
        val r = DeadReckoner(factor = 4)
        val q = listOf(Point(0f, 0f), Point(10f, 0f), Point(10f, 10f), Point(0f, 10f))
        r.onDecoded(r.markDecodeStart(), mapOf("A" to q), 0)
        repeat(5) { r.onMotion(Similarity(1f, 0f, 5f, 0f), it * 10L) }
        val token = r.markDecodeStart()
        val fresh = listOf(Point(50f, 5f), Point(60f, 5f), Point(60f, 15f), Point(50f, 15f))
        assertEquals(50f, r.onDecoded(token, mapOf("A" to fresh), 60).getValue("A")[0].x, 1e-3f)
    }

    @Test fun resyncErrorMeasuresDriftBetweenReckonedAndFreshDecode() {
        val r = DeadReckoner(factor = 4)
        val q = listOf(Point(0f, 0f), Point(10f, 0f), Point(10f, 10f), Point(0f, 10f))
        r.onDecoded(r.markDecodeStart(), mapOf("A" to q), 0)
        assertEquals(-1f, r.lastResyncError, 0f) // first sighting: nothing to compare with
        // Vision says the scene moved 2 downsampled px (8 full-res px) right: reckoned x = 8.
        r.onMotion(Similarity(1f, 0f, 2f, 0f), 10)
        // A decode starts on this frame; the true position at that moment turns out to be x = 11.
        val token = r.markDecodeStart()
        // One more frame of motion (1 px = 4 full-res px) happens while it runs.
        r.onMotion(Similarity(1f, 0f, 1f, 0f), 20)
        val truthAtMark = listOf(Point(11f, 0f), Point(21f, 0f), Point(21f, 10f), Point(11f, 10f))
        r.onDecoded(token, mapOf("A" to truthAtMark), 30)
        // Reckoned = 12, fresh decode advanced to the same frame = 15 -> drift 3 px.
        assertEquals(3f, r.lastResyncError, 1e-3f)
    }
}
