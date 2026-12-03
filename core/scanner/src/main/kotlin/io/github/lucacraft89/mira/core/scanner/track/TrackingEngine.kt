// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import io.github.lucacraft89.mira.core.scanner.inertial.GyroBuffer
import io.github.lucacraft89.mira.core.scanner.inertial.GyroMotionModel
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.hypot

/** A decoder result: corners in upright full-resolution crop px of the frame it was decoded from. */
class DecodedQuad(val text: String, val corners: List<Point>) {
    init { require(corners.size == 4) { "4 corners" } }
}

enum class MotionSource { None, Vision, Gyro, Coast }

data class EngineConfig(
    /** Frames of history kept for decode re-anchoring and preview lookups (~2 s at 30 fps). */
    val historySize: Int = 64,
    /** A code not decoded for this long is forgotten by the engine (the UI tracker usually drops it earlier). */
    val maxTrackAgeMs: Long = 1500,
    /** Per-code LK refinement (parallax, codes moved by hand). */
    val localRefine: Boolean = true,
    /** Never extrapolate a preview lookup further than this past the newest analysis frame. */
    val maxExtrapolationMs: Long = 100,
    /**
     * Velocity decay per frame while coasting without any motion measurement. Field reports show vision missing
     * single frames in the middle of smooth motion, where keeping most of the velocity is right; longer gaps still
     * decay to rest.
     */
    val coastDecay: Float = 0.85f,
)

/** What one analysis frame produced. Quads are in upright full-resolution crop px. */
class FrameResult(
    val timestampNs: Long,
    val tracks: Map<String, List<Point>>,
    val source: MotionSource,
    /** The motion that moved the outlines is reliable (vision with enough support, or a trusted gyro). */
    val trusted: Boolean,
    val inliers: Int,
    val confidence: Float,
    /** Codes whose own motion was measured this frame (vs. carried by the global motion). */
    val locallyTracked: Int,
    /** Points vision tracked this frame, and why vision was not used ([VisionMiss.None] when it was). */
    val points: Int,
    val visionMiss: VisionMiss,
    /** Smoothed scene velocity at the image centre, full-res px/s. */
    val velocityX: Float,
    val velocityY: Float,
    /** Drift found when decodes were applied this frame: (code text, full-res px), one per already-tracked code. */
    val resyncErrors: List<Pair<String, Float>>,
    val motionMs: Float,
)

/**
 * The tracking core, free of Android so it runs in unit tests and the simulator.
 *
 *  * Every analysis frame ([onFrame]): global camera motion by LK + robust similarity (seeded by the gyro when the
 *    gyro model is trusted, else by constant velocity), then each code's own motion inside its quad. When vision
 *    fails (blur, flat scene) the learned gyro model, then a decaying constant velocity, stand in.
 *  * Decodes ([submitDecode], any thread) are applied at the start of the next frame: the decoded corners describe
 *    the frame they were decoded from, so they are carried forward through the per-frame motion recorded since that
 *    exact frame (by timestamp) — not since "whenever the decode started".
 *  * Drawing ([quadsAt], any thread): the quads for a preview frame are looked up by that frame's sensor timestamp
 *    (exact match, interpolation, or at most [EngineConfig.maxExtrapolationMs] of extrapolation). Preview and
 *    analysis frames come from the same captures, so in-frame outlines need no guessing about latency.
 *
 * [onFrame] must be called from one thread. Coordinates: upright full-resolution crop px.
 */
class TrackingEngine(
    private val gyro: GyroBuffer? = null,
    private val config: EngineConfig = EngineConfig(),
) {
    private class Track(val id: String, var corners: List<Point>, var lastDecodeNs: Long) {
        /** Code motion relative to the global motion in the last frame (tracking px), persisted as a prior. */
        var relX = 0f
        var relY = 0f

        /** Smoothed size of that relative motion, and whether the code currently moves on its own. */
        var deviation = 0f
        var independent = false
    }

    private class Record(
        val tsNs: Long,
        /** Motion previous record -> this one, full-res px. */
        val global: Similarity,
        val steps: Map<String, Similarity>,
        val corners: MutableMap<String, List<Point>>,
    )

    private val lock = Any()
    private val pending = ConcurrentLinkedQueue<Pair<Long, List<DecodedQuad>>>()
    private val tracks = LinkedHashMap<String, Track>()
    private val history = ArrayDeque<Record>()

    private var prevPyr = Pyramid()
    private var curPyr = Pyramid()
    private var hasPrev = false
    private var prevTs = 0L
    private var scale = 1f
    private var fullWidth = 0f

    private var lastStep: Similarity? = null

    /**
     * Motion the gyro model did not explain on the last vision frame (dx/W, dy/W, dθ; mostly hand translation, which
     * a gyroscope cannot sense). Added to gyro predictions, and decayed like a coasting velocity while vision is out,
     * so a partly-explaining gyro still beats coasting and never does worse than it.
     */
    private var residual: DoubleArray? = null
    private var lastDtNs = 0L
    private var vx = 0f
    private var vy = 0f

    private val global = GlobalMotion()
    private val refiner = QuadRefiner()
    val gyroModel = GyroMotionModel()

    /** Queues a decode of the frame captured at [frameTsNs]; applied at the start of the next [onFrame]. */
    fun submitDecode(frameTsNs: Long, codes: List<DecodedQuad>) {
        pending.add(frameTsNs to codes)
    }

    fun reset() {
        synchronized(lock) {
            tracks.clear()
            history.clear()
        }
        pending.clear()
        hasPrev = false
        lastStep = null
        residual = null
        vx = 0f
        vy = 0f
        gyroModel.reset()
    }

    /**
     * @param image upright tracking image (see [FramePrep]); copied, the caller may reuse the buffer
     * @param scale full-resolution px per tracking px
     * @param zoom current zoom ratio (the gyro model is learned zoom-independent)
     * @param useGyro allow the gyro to seed and stand in for vision
     */
    fun onFrame(image: GrayImage, scale: Float, timestampNs: Long, zoom: Float = 1f, useGyro: Boolean = true): FrameResult {
        val t0 = System.nanoTime()
        if (hasPrev && (image.width != curPyr.width || image.height != curPyr.height || scale != this.scale)) reset()
        this.scale = scale
        fullWidth = image.width * scale
        val swap = prevPyr
        prevPyr = curPyr
        curPyr = swap
        curPyr.build(image)

        val resync = applyDecodes()

        if (!hasPrev || timestampNs <= prevTs) {
            hasPrev = true
            prevTs = timestampNs
            record(timestampNs, Similarity.IDENTITY, emptyMap())
            return result(timestampNs, MotionSource.None, false, null, 0, resync, t0)
        }
        val dtNs = timestampNs - prevTs
        val cx = image.width / 2f
        val cy = image.height / 2f
        val gyroOk = useGyro && gyro != null

        // 1) global motion, seeded by the best available prior
        val gyroPred = if (gyroOk) gyroModel.predict(gyro!!, prevTs, timestampNs) else null
        val gyroStep = gyroPred?.let { p -> toStep(residual?.let { r -> DoubleArray(3) { p[it] + r[it] } } ?: p, cx, cy, zoom) }
        val velocityPrior = lastStep?.let { s -> if (lastDtNs > 0) s.fraction(dtNs.toFloat() / lastDtNs) else s }
        val prior = gyroStep ?: velocityPrior
        val vision = global.estimate(prevPyr, curPyr, prior) ?: if (prior != null) global.estimate(prevPyr, curPyr, null) else null
        val visionOk = vision != null && vision.confidence >= MIN_CONFIDENCE
        val miss = when {
            visionOk -> VisionMiss.None
            vision != null -> VisionMiss.LowConfidence
            else -> global.lastMiss
        }
        val points = global.lastTracked

        if (visionOk) {
            val t = vision!!.transform
            val k = scale / (fullWidth * zoom)
            val measured = doubleArrayOf(((t.applyX(cx, cy) - cx) * k).toDouble(), ((t.applyY(cx, cy) - cy) * k).toDouble(), t.rotation.toDouble())
            residual = gyroPred?.let { p -> DoubleArray(3) { measured[it] - p[it] } }
            if (gyroOk && vision.confidence >= GYRO_LEARN_CONFIDENCE) gyroModel.observe(gyro!!, prevTs, timestampNs, measured)
        } else {
            residual?.let { r -> for (i in 0 until 3) r[i] *= config.coastDecay.toDouble() }
        }

        val (step, source) = when {
            visionOk -> vision!!.transform to MotionSource.Vision
            gyroStep != null -> gyroStep to MotionSource.Gyro
            lastStep != null -> lastStep!!.fraction(config.coastDecay) to MotionSource.Coast
            else -> Similarity.IDENTITY to MotionSource.None
        }
        lastStep = if (source == MotionSource.None) null else step
        lastDtNs = dtNs

        // 2) each code's own motion
        val steps = HashMap<String, Similarity>()
        var local = 0
        val moved = HashMap<String, List<Point>>()
        for (t in tracks.values) {
            val guess = step.translated(t.relX, t.relY)
            val small = Quads.scale(t.corners, 1f / scale)
            val lm = if (config.localRefine && source == MotionSource.Vision) refiner.measure(prevPyr, curPyr, small, guess, step) else null
            if (lm != null) {
                t.deviation += (hypot(lm.relX, lm.relY) - t.deviation) * DEVIATION_SMOOTHING
                t.independent = if (t.independent) t.deviation > INDEPENDENT_EXIT_PX else t.deviation > INDEPENDENT_ENTER_PX
            }
            val s = when {
                lm == null -> guess
                !t.independent -> step
                lm.fit != null && differsInShape(lm.fit.transform, step) -> lm.fit.transform
                else -> step.translated(lm.relX, lm.relY)
            }
            if (lm != null && t.independent) {
                local++
                val c = Quads.centroid(small)
                t.relX = s.applyX(c.x, c.y) - step.applyX(c.x, c.y)
                t.relY = s.applyY(c.x, c.y) - step.applyY(c.x, c.y)
            } else {
                t.relX *= REL_DECAY
                t.relY *= REL_DECAY
            }
            val full = s.rescaled(scale)
            steps[t.id] = full
            moved[t.id] = full.apply(t.corners)
        }

        // 3) commit
        val dt = dtNs / 1e9f
        val sx = (step.applyX(cx, cy) - cx) * scale / dt
        val sy = (step.applyY(cx, cy) - cy) * scale / dt
        if (source == MotionSource.None) { vx = 0f; vy = 0f } else { vx += (sx - vx) * 0.5f; vy += (sy - vy) * 0.5f }
        synchronized(lock) {
            for ((id, c) in moved) tracks[id]?.corners = c
            tracks.values.removeAll { (timestampNs - it.lastDecodeNs) / 1_000_000 > config.maxTrackAgeMs }
            record(timestampNs, step.rescaled(scale), steps)
        }
        prevTs = timestampNs
        val trusted = (source == MotionSource.Vision) || source == MotionSource.Gyro
        return result(timestampNs, source, trusted, vision, local, resync, t0, points, miss)
    }

    /** Must hold [lock] or be on the analysis thread before any reader exists. */
    private fun record(ts: Long, globalStep: Similarity, steps: Map<String, Similarity>) {
        synchronized(lock) {
            history.addLast(Record(ts, globalStep, steps, tracks.mapValuesTo(HashMap()) { it.value.corners }))
            while (history.size > config.historySize) history.removeFirst()
        }
    }

    /** Applies queued decodes against the history; returns the re-sync drift of already-tracked codes. */
    private fun applyDecodes(): List<Pair<String, Float>> {
        if (pending.isEmpty()) return emptyList()
        val errors = ArrayList<Pair<String, Float>>()
        synchronized(lock) {
            while (true) {
                val (ts, codes) = pending.poll() ?: break
                val start = history.indexOfFirst { abs(it.tsNs - ts) < SAME_FRAME_NS }
                if (start < 0) continue // older than the history (or from before a reset): useless
                for (code in codes) {
                    var c = code.corners
                    history[start].corners[code.text] = c
                    for (i in start + 1 until history.size) {
                        val r = history[i]
                        c = (r.steps[code.text] ?: r.global).apply(c)
                        r.corners[code.text] = c
                    }
                    val t = tracks[code.text]
                    if (t == null) {
                        tracks[code.text] = Track(code.text, c, ts)
                    } else {
                        errors += code.text to Quads.centroidDistance(t.corners, c)
                        t.corners = c
                        t.lastDecodeNs = maxOf(t.lastDecodeNs, ts)
                    }
                }
            }
        }
        return errors
    }

    /**
     * Quads of the live codes as seen in a (preview) frame captured at [tsNs] (same clock as [onFrame]). Exact for an
     * analysed frame, interpolated between two, extrapolated with each code's last motion past the newest one.
     */
    fun quadsAt(tsNs: Long): Map<String, List<Point>> = synchronized(lock) {
        if (history.isEmpty() || tracks.isEmpty()) return emptyMap()
        val newest = history.last()
        val out = LinkedHashMap<String, List<Point>>()
        if (tsNs >= newest.tsNs) {
            val gap = tsNs - newest.tsNs
            val interval = if (history.size >= 2) newest.tsNs - history[history.size - 2].tsNs else 0L
            val f = if (interval <= 0 || gap > config.maxExtrapolationMs * 1_000_000) 0f else gap.toFloat() / interval
            for (id in tracks.keys) {
                val c = newest.corners[id] ?: tracks.getValue(id).corners
                val s = newest.steps[id] ?: newest.global
                out[id] = if (f == 0f) c else s.fraction(f).apply(c)
            }
            return out
        }
        val after = history.indexOfFirst { it.tsNs >= tsNs }
        if (after <= 0) {
            for (id in tracks.keys) out[id] = history.first().corners[id] ?: continue
            return out
        }
        val a = history[after - 1]
        val b = history[after]
        val f = (tsNs - a.tsNs).toFloat() / (b.tsNs - a.tsNs)
        for (id in tracks.keys) {
            val ca = a.corners[id]
            val cb = b.corners[id]
            out[id] = when {
                ca != null && cb != null -> Quads.lerp(ca, cb, f)
                else -> cb ?: ca ?: continue
            }
        }
        out
    }

    /** Current tracks (upright full-res px). */
    fun tracks(): Map<String, List<Point>> = synchronized(lock) { tracks.mapValuesTo(LinkedHashMap()) { it.value.corners } }

    /** Gyro-model output (dx/W, dy/W, dθ) -> similarity in tracking px about the image centre. */
    private fun toStep(m: DoubleArray, cx: Float, cy: Float, zoom: Float): Similarity {
        val k = fullWidth * zoom / scale
        return Similarity.aboutPoint(cx, cy, m[2].toFloat(), 1f, (m[0] * k).toFloat(), (m[1] * k).toFloat())
    }

    private fun result(
        ts: Long, source: MotionSource, trusted: Boolean, vision: MotionResult?, local: Int, resync: List<Pair<String, Float>>, t0: Long,
        points: Int = 0, miss: VisionMiss = VisionMiss.None,
    ) =
        FrameResult(
            timestampNs = ts,
            tracks = tracks(),
            source = source,
            trusted = trusted,
            inliers = vision?.inliers ?: 0,
            confidence = vision?.confidence ?: 0f,
            locallyTracked = local,
            points = points,
            visionMiss = miss,
            velocityX = vx,
            velocityY = vy,
            resyncErrors = resync,
            motionMs = (System.nanoTime() - t0) / 1e6f,
        )

    /** The code's own fit rotates or scales differently from the background (a code turned or brought closer). */
    private fun differsInShape(own: Similarity, global: Similarity): Boolean =
        abs(own.scale / global.scale - 1f) > SHAPE_SCALE || abs(own.rotation - global.rotation) > SHAPE_ROTATION

    private companion object {
        const val DEVIATION_SMOOTHING = 0.3f
        /** Relative motion (tracking px per frame) above which a code is treated as moving on its own, and below
         *  which it rejoins the background; the gap is hysteresis. */
        const val INDEPENDENT_ENTER_PX = 0.5f
        const val INDEPENDENT_EXIT_PX = 0.25f
        const val SHAPE_SCALE = 0.01f
        const val SHAPE_ROTATION = 0.01f
        const val MIN_CONFIDENCE = 0.3f
        const val GYRO_LEARN_CONFIDENCE = 0.6f
        const val REL_DECAY = 0.5f
        const val SAME_FRAME_NS = 1_000_000L
    }
}
