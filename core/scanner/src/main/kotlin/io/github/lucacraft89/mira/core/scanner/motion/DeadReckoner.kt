// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import io.github.lucacraft89.mira.core.scanner.tracker.Point

/**
 * Keeps each tracked code's quad glued to the scene between (slow) decodes.
 *
 * Decoding takes tens of milliseconds, so a freshly decoded quad describes a frame that is already old.
 * The reckoner accumulates the camera motion measured on every frame *since the decode's frame was captured*
 * and applies it to the decoded quad, then keeps applying each new frame's motion until the next decode refreshes it.
 *
 * Coordinates: quads live in the upright, full-resolution crop space (what zxing-cpp reports). Motion arrives in
 * the downsampled space; [factor] converts it. Thread-safe: the analysis thread feeds motion, the decode thread
 * feeds results.
 */
class DeadReckoner(private val factor: Int, private val maxAgeMs: Long = 1000) {
    private class Quad(var corners: List<Point>, var decodedAtMs: Long)

    private val quads = LinkedHashMap<String, Quad>()

    /**
     * After [onDecoded]: the largest distance (full-res px) between a code's dead-reckoned position and the fresh decode,
     * both as of the latest frame. It is the tracking error that had accumulated since the previous decode of that
     * code; -1 when no code was already tracked.
     */
    @get:Synchronized
    var lastResyncError: Float = -1f
        private set
    private var sinceMark = Similarity.IDENTITY
    private var markToken = 0L

    /** Called on the analysis thread for every frame with the estimated motion previous -> current (null = unknown, hold). */
    @Synchronized
    fun onMotion(motion: Similarity?, nowMs: Long): Map<String, List<Point>> {
        val m = motion ?: Similarity.IDENTITY
        sinceMark = sinceMark then m
        val full = toFullRes(m)
        val it = quads.entries.iterator()
        while (it.hasNext()) {
            val q = it.next().value
            if (nowMs - q.decodedAtMs > maxAgeMs) { it.remove(); continue }
            q.corners = q.corners.map { p -> Point(full.applyX(p.x, p.y), full.applyY(p.x, p.y)) }
        }
        return snapshot()
    }

    /** A decode starts on the current frame. Returns a token to pass to [onDecoded]. */
    @Synchronized
    fun markDecodeStart(): Long {
        sinceMark = Similarity.IDENTITY
        return ++markToken
    }

    /**
     * A decode finished. [detections] are in the coordinates of the frame captured at [markDecodeStart];
     * they are advanced by the motion seen since then. Returns the refreshed quads (all tracked codes).
     */
    @Synchronized
    fun onDecoded(token: Long, detections: Map<String, List<Point>>, nowMs: Long): Map<String, List<Point>> {
        val advance = if (token == markToken) toFullRes(sinceMark) else Similarity.IDENTITY
        var worst = -1f
        for ((text, corners) in detections) {
            val moved = corners.map { p -> Point(advance.applyX(p.x, p.y), advance.applyY(p.x, p.y)) }
            val q = quads[text]
            if (q == null) {
                quads[text] = Quad(moved, nowMs)
            } else {
                worst = maxOf(worst, centroidDistance(q.corners, moved))
                q.corners = moved
                q.decodedAtMs = nowMs
            }
        }
        lastResyncError = worst
        return snapshot()
    }

    @Synchronized
    fun clear() {
        quads.clear()
        sinceMark = Similarity.IDENTITY
    }

    private fun centroidDistance(a: List<Point>, b: List<Point>): Float {
        val ax = a.sumOf { it.x.toDouble() } / a.size
        val ay = a.sumOf { it.y.toDouble() } / a.size
        val bx = b.sumOf { it.x.toDouble() } / b.size
        val by = b.sumOf { it.y.toDouble() } / b.size
        return Math.hypot(ax - bx, ay - by).toFloat()
    }

    private fun snapshot(): Map<String, List<Point>> = quads.mapValuesTo(LinkedHashMap()) { it.value.corners }

    /** x_full' = f * T(x_full / f): rotation/scale unchanged, translation scaled by f. */
    private fun toFullRes(m: Similarity) = Similarity(m.a, m.b, m.tx * factor, m.ty * factor)
}
