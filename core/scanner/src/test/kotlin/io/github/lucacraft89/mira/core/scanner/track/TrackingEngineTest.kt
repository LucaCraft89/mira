// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import io.github.lucacraft89.mira.core.scanner.sim.Texture
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Engine semantics on a uniformly panning texture: tracking image 200x340, full resolution 2x that. The scene moves
 * by [STEP] tracking px per frame to the right, so a full-res point moves by 2 * STEP.
 */
class TrackingEngineTest {
    private val texture = Texture(512, seed = 9)
    private val w = 200
    private val h = 340

    private fun frame(k: Int, flat: Boolean = false): GrayImage {
        val d = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            d[y * w + x] = if (flat) 120 else texture.sample(x - STEP * k + 300.0, y + 50.0).toByte()
        }
        return GrayImage(d, w, h)
    }

    private fun ts(k: Int) = 1_000_000_000L + k * FRAME_NS

    /** Ground-truth full-res quad of a code that sits at (100..200, 200..300) full-res px in frame 0. */
    private fun quad(k: Int): List<Point> {
        val dx = 2f * STEP * k
        return listOf(Point(100f + dx, 200f), Point(200f + dx, 200f), Point(200f + dx, 300f), Point(100f + dx, 300f))
    }

    private fun assertQuad(want: List<Point>, got: List<Point>?, tol: Float = 0.6f) {
        requireNotNull(got) { "no quad" }
        for (i in 0 until 4) {
            assertEquals("x$i", want[i].x, got[i].x, tol)
            assertEquals("y$i", want[i].y, got[i].y, tol)
        }
    }

    private fun run(engine: TrackingEngine, frames: IntRange, onFrame: (Int, FrameResult) -> Unit = { _, _ -> }) {
        for (k in frames) onFrame(k, engine.onFrame(frame(k), 2f, ts(k)))
    }

    @Test fun aDecodeIsCarriedFromItsOwnFrameToTheCurrentOne() {
        val e = TrackingEngine()
        run(e, 0..6)
        // The decoder finished frame 2 only now: its corners describe frame 2, the engine must move them to frame 7.
        e.submitDecode(ts(2), listOf(DecodedQuad("A", quad(2))))
        val r = e.onFrame(frame(7), 2f, ts(7))
        assertQuad(quad(7), r.tracks["A"])
        run(e, 8..12) { k, res -> assertQuad(quad(k), res.tracks["A"]) }
    }

    @Test fun reDecodingAnAlreadyTrackedCodeReportsTheDrift() {
        val e = TrackingEngine()
        run(e, 0..3)
        e.submitDecode(ts(3), listOf(DecodedQuad("A", quad(3))))
        run(e, 4..6)
        val off = quad(5).map { Point(it.x + 7f, it.y) } // a decode 7 px away from where tracking has it
        e.submitDecode(ts(5), listOf(DecodedQuad("A", off)))
        val r = e.onFrame(frame(7), 2f, ts(7))
        assertEquals(1, r.resyncErrors.size)
        assertEquals(7f, r.resyncErrors[0].second, 0.6f)
        assertQuad(quad(7).map { Point(it.x + 7f, it.y) }, r.tracks["A"]) // the decode wins
    }

    @Test fun decodesOfUnknownFramesAreIgnored() {
        val e = TrackingEngine()
        run(e, 0..3)
        e.submitDecode(ts(3) + 5_000_000, listOf(DecodedQuad("A", quad(3)))) // no such frame
        assertTrue(e.onFrame(frame(4), 2f, ts(4)).tracks.isEmpty())
    }

    @Test fun previewFramesAreLookedUpByTimestamp() {
        val e = TrackingEngine()
        run(e, 0..2)
        e.submitDecode(ts(2), listOf(DecodedQuad("A", quad(2))))
        run(e, 3..8)
        assertQuad(quad(6), e.quadsAt(ts(6))["A"])                        // an analysed frame: exact
        assertQuad(quad(6).map { Point(it.x + STEP, it.y) }, e.quadsAt(ts(6) + FRAME_NS / 2)["A"]) // between two
        assertQuad(quad(8).map { Point(it.x + STEP, it.y) }, e.quadsAt(ts(8) + FRAME_NS / 2)["A"]) // just ahead
        assertQuad(quad(8), e.quadsAt(ts(8) + 500_000_000)["A"])          // too far ahead: no wild extrapolation
    }

    @Test fun codesNotDecodedForTooLongAreForgotten() {
        val e = TrackingEngine(config = EngineConfig(maxTrackAgeMs = 200))
        run(e, 0..1)
        e.submitDecode(ts(1), listOf(DecodedQuad("A", quad(1))))
        run(e, 2..6) { _, r -> assertTrue("A" in r.tracks) }               // 167 ms after its decode
        assertTrue(e.onFrame(frame(9), 2f, ts(9)).tracks.isEmpty())       // 267 ms
    }

    @Test fun withoutVisionOrGyroTheLastMotionCoastsAndDecays() {
        val e = TrackingEngine()
        run(e, 0..2)
        e.submitDecode(ts(2), listOf(DecodedQuad("A", quad(2))))
        run(e, 3..5)
        val before = e.tracks().getValue("A")
        val r1 = e.onFrame(frame(6, flat = true), 2f, ts(6))
        assertEquals(MotionSource.Coast, r1.source)
        assertTrue(!r1.trusted)
        val moved1 = r1.tracks.getValue("A")[0].x - before[0].x
        val r2 = e.onFrame(frame(7, flat = true), 2f, ts(7))
        val moved2 = r2.tracks.getValue("A")[0].x - r1.tracks.getValue("A")[0].x
        val decay = EngineConfig().coastDecay
        assertEquals(2f * STEP * decay, moved1, 0.3f)
        assertEquals(moved1 * decay, moved2, 0.3f)
    }

    @Test fun aNewFrameSizeStartsOver() {
        val e = TrackingEngine()
        run(e, 0..2)
        e.submitDecode(ts(2), listOf(DecodedQuad("A", quad(2))))
        run(e, 3..3)
        val small = GrayImage(ByteArray(100 * 170) { 100 }, 100, 170)
        assertTrue(e.onFrame(small, 4f, ts(4)).tracks.isEmpty())
    }

    private companion object {
        const val STEP = 3
        const val FRAME_NS = 33_333_333L
    }
}
