// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.sim

import io.github.lucacraft89.mira.core.scanner.inertial.GyroBuffer
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** What a tracking pipeline must offer to be driven by the simulator. Coordinates: upright crop px. */
interface SimPipeline {
    val name: String

    /** One analysis frame. Returns the tracked quads as of this frame. */
    fun onFrame(plane: ByteArray, sensor: SimSensor, tsNs: Long, zoom: Float): Map<String, List<Point>>

    /** The decoder picked up the frame just passed to [onFrame]. */
    fun onDecodeStart(tsNs: Long) {}

    /** The decode of the frame captured at [frameTsNs] finished (between analysis frames). */
    fun onDecoded(frameTsNs: Long, codes: Map<String, List<Point>>)

    /** Quads to draw on a preview frame captured at [tsNs]. */
    fun quadsAt(tsNs: Long): Map<String, List<Point>>
}

/** Synthetic gyroscope: angular rate = [mapping] x (normalised image velocity at the centre, roll rate). */
class SimGyro(
    private val scene: SimScene,
    /** Row-major 3x3: unknown to the tracker, which must learn it (axis swap, signs, focal length). */
    private val mapping: DoubleArray = doubleArrayOf(0.0, 1.6, 0.0, -1.6, 0.0, 0.0, 0.0, 0.0, -1.0),
    /** Gyro samples describe the motion this long *before* their timestamp. */
    private val lagSec: Double = 0.02,
    private val rateHz: Double = 400.0,
    private val noise: Double = 0.01,
    seed: Int = 11,
    /** Part of the camera's pan (world units over time) that is hand *translation*: the gyroscope cannot see it. */
    private val hidden: ((Double) -> Pair<Double, Double>)? = null,
) {
    private val r = Random(seed)
    private var nextT = 0.0

    /** Appends samples up to time [t] (seconds). */
    fun fillTo(buffer: GyroBuffer, t: Double, baseNs: Long) {
        while (nextT <= t) {
            val m = nextT - lagSec
            val (vx, vy, va) = imageRates(m)
            val w = DoubleArray(3) { i -> mapping[i * 3] * vx + mapping[i * 3 + 1] * vy + mapping[i * 3 + 2] * va + r.nextDouble(-noise, noise) }
            buffer.add(baseNs + (nextT * 1e9).toLong(), w[0].toFloat(), w[1].toFloat(), w[2].toFloat())
            nextT += 1.0 / rateHz
        }
    }

    private fun imageRates(t: Double): Triple<Double, Double, Double> {
        val h = 0.001
        val a = scene.camera(t)
        val b = scene.camera(t + h)
        // Where the world point at the centre at t appears at t + h, relative to the centre.
        val ha = hidden?.invoke(t) ?: (0.0 to 0.0)
        val hb = hidden?.invoke(t + h) ?: (0.0 to 0.0)
        val dx = (a.cx - ha.first) - (b.cx - hb.first)
        val dy = (a.cy - ha.second) - (b.cy - hb.second)
        val c = kotlin.math.cos(b.angle) * b.scale
        val s = sin(b.angle) * b.scale
        val w = scene.sensor.uprightWidth
        return Triple((c * dx - s * dy) / h / w, (s * dx + c * dy) / h / w, (b.angle - a.angle) / h)
    }
}

data class SimResult(
    val scenario: String,
    val pipeline: String,
    /** Mean corner error (upright px) on analysis frames where the code is visible and was decoded before. */
    val meanErr: Double,
    val p95Err: Double,
    val maxErr: Double,
    /** Same, for preview frames half a frame after the analysis frame. */
    val previewMeanErr: Double,
    /** Share of such frames in which the pipeline had no quad for the code. */
    val lostPct: Double,
    val msPerFrame: Double,
) {
    override fun toString() = "%-14s %-4s err mean %6.2f  p95 %6.2f  max %7.2f | preview %6.2f | lost %5.1f%% | %5.2f ms/frame"
        .format(scenario, pipeline, meanErr, p95Err, maxErr, previewMeanErr, lostPct, msPerFrame)
}

data class Scenario(
    val name: String,
    val scene: () -> SimScene,
    val frames: Int = 120,
    val fps: Double = 30.0,
    /** Decode compute time (frame capture -> result), s. */
    val decodeSec: Double = 0.09,
    /** Above this image speed (px/s) a decode fails (motion blur). */
    val decodeSpeedLimit: Double = 900.0,
    val decodeSuccess: Double = 0.9,
    /** Camera translation the gyro does not see (see [SimGyro]). */
    val gyroHidden: ((Double) -> Pair<Double, Double>)? = null,
)

object SimRunner {
    const val BASE_NS = 5_000_000_000L

    fun run(scenario: Scenario, onError: ((frame: Int, err: Double) -> Unit)? = null, pipelineFactory: (GyroBuffer) -> SimPipeline): SimResult {
        val scene = scenario.scene()
        val gyroBuffer = GyroBuffer()
        val gyro = SimGyro(scene, hidden = scenario.gyroHidden)
        val pipeline = pipelineFactory(gyroBuffer)
        val rnd = Random(42)
        val plane = ByteArray(scene.sensor.rowStride * scene.sensor.planeHeight)
        val decodedOnce = HashSet<String>()
        var pending: Triple<Double, Long, Map<String, List<Point>>>? = null // readyAt, frame ts, result
        val errs = ArrayList<Double>()
        val previewErrs = ArrayList<Double>()
        var lost = 0
        var eligible = 0
        var pipelineNs = 0L

        for (k in 0 until scenario.frames) {
            val t = k / scenario.fps
            val ts = BASE_NS + (t * 1e9).toLong()
            gyro.fillTo(gyroBuffer, t + 0.08, BASE_NS)
            pending?.let { (readyAt, fts, codes) ->
                if (readyAt <= t) {
                    pipeline.onDecoded(fts, codes)
                    decodedOnce += codes.keys
                    pending = null
                }
            }
            scene.render(t, plane)
            val t0 = System.nanoTime()
            val quads = pipeline.onFrame(plane, scene.sensor, ts, 1f)
            pipelineNs += System.nanoTime() - t0

            if (pending == null) {
                pipeline.onDecodeStart(ts)
                val truth = scene.truth(t)
                val ok = scene.speedAt(t) < scenario.decodeSpeedLimit && scene.contrast(t) > 0.3 && rnd.nextDouble() < scenario.decodeSuccess
                val result = if (!ok) emptyMap() else truth.filterValues { scene.fullyVisible(it) }
                    .mapValues { (_, c) -> c.map { Point(it.x + rnd.nextGaussian(0.6f), it.y + rnd.nextGaussian(0.6f)) } }
                pending = Triple(t + scenario.decodeSec, ts, result)
            }

            if (k < 10) continue // warm-up: first decodes
            val truth = scene.truth(t)
            val half = 0.5 / scenario.fps
            val previewTruth = scene.truth(t + half)
            val preview = pipeline.quadsAt(ts + (half * 1e9).toLong())
            for ((id, corners) in truth) {
                if (id !in decodedOnce || !scene.fullyVisible(corners, -40f)) continue
                eligible++
                val q = quads[id]
                if (q == null) { lost++; continue }
                errs += cornerError(q, corners)
                onError?.invoke(k, errs.last())
                preview[id]?.let { previewErrs += cornerError(it, previewTruth.getValue(id)) }
            }
        }
        errs.sort()
        return SimResult(
            scenario = scenario.name,
            pipeline = pipeline.name,
            meanErr = errs.averageOr(),
            p95Err = if (errs.isEmpty()) Double.NaN else errs[(errs.size * 0.95).toInt().coerceAtMost(errs.size - 1)],
            maxErr = errs.maxOrNull() ?: Double.NaN,
            previewMeanErr = previewErrs.averageOr(),
            lostPct = if (eligible == 0) 0.0 else 100.0 * lost / eligible,
            msPerFrame = pipelineNs / 1e6 / scenario.frames,
        )
    }

    fun cornerError(a: List<Point>, b: List<Point>): Double = a.indices.sumOf { hypot((a[it].x - b[it].x).toDouble(), (a[it].y - b[it].y).toDouble()) } / a.size

    private fun List<Double>.averageOr() = if (isEmpty()) Double.NaN else average()

    private fun Random.nextGaussian(sigma: Float): Float {
        // Box-Muller
        val u = nextDouble().coerceAtLeast(1e-12)
        val v = nextDouble()
        return (kotlin.math.sqrt(-2 * kotlin.math.ln(u)) * kotlin.math.cos(2 * PI * v) * sigma).toFloat()
    }
}

/** The scripted scenarios every tracking pipeline is measured on. World centre (512, 512); code 200 px. */
object Scenarios {
    private fun code(text: String = "A", x: Double = 512.0, y: Double = 512.0, seed: Int = 1, parallax: Double = 1.0, own: (Double) -> Pair<Double, Double> = { 0.0 to 0.0 }, size: Double = 200.0) =
        SimCode(text, x, y, size, seed, parallax, own)

    /** Deterministic ~30% of frames, in runs of one or two. */
    private fun missed(frame: Int): Boolean = ((frame * 7919L + 13) % 10).toInt() < 3

        private fun osc(a: Double, f: Double, t: Double, phase: Double = 0.0) = a * sin(2 * PI * f * t + phase)

    val ALL = listOf(
        Scenario("static", { SimScene(codes = listOf(code()), camera = { t -> Pose(512 + osc(0.6, 7.0, t), 512 + osc(0.6, 5.0, t, 1.0)) }) }),
        Scenario("slow-pan", { SimScene(codes = listOf(code()), camera = { t -> Pose(512 + osc(120.0, 0.3, t), 512 + osc(80.0, 0.25, t, 0.5)) }) }),
        Scenario("fast-pan", { SimScene(codes = listOf(code()), camera = { t -> Pose(512 + osc(150.0, 1.2, t), 512 + osc(120.0, 0.9, t, 0.7)) }) }),
        Scenario("shake", { SimScene(codes = listOf(code()), camera = { t -> Pose(512 + osc(40.0, 3.0, t), 512 + osc(40.0, 2.6, t, 1.3), osc(0.05, 2.0, t)) }) }),
        Scenario("rotate-zoom", {
            SimScene(codes = listOf(code()), camera = { t -> Pose(512 + osc(30.0, 0.5, t), 512.0, osc(0.4, 0.4, t), 1.0 + osc(0.25, 0.3, t)) })
        }),
        Scenario("parallax", { SimScene(codes = listOf(code(parallax = 1.6)), camera = { t -> Pose(512 + osc(110.0, 0.5, t), 512 + osc(60.0, 0.4, t)) }) }),
        Scenario("moving-code", {
            SimScene(codes = listOf(code(own = { t -> osc(80.0, 0.8, t) to osc(50.0, 1.1, t) })), camera = { t -> Pose(512 + osc(0.6, 7.0, t), 512.0) })
        }),
        Scenario("blur-swing", {
            val cam = { t: Double -> Pose(512 + osc(150.0, 1.5, t), 512 + osc(40.0, 0.7, t)) }
            SimScene(codes = listOf(code()), camera = cam, exposure = { 1.0 / 60 })
        }),
        Scenario("vision-dropout", {
            // Half a second of washed-out, featureless frames mid-swing: only the gyro knows where the code went.
            val cam = { t: Double -> Pose(512 + osc(140.0, 0.7, t), 512 + osc(70.0, 0.5, t, 0.4)) }
            SimScene(codes = listOf(code()), camera = cam, contrast = { t -> if (t in 2.0..2.5) 0.02 else 1.0 })
        }, frames = 150),
        // Hand-held, like the field: rolling shutter, more sensor noise, a low-texture "paper" background with several
        // codes, uneven motion (slow drift + bursts).
        Scenario("handheld-paper", {
            SimScene(
                codes = listOf(
                    code("A", 420.0, 380.0, seed = 1, size = 150.0), code("B", 620.0, 400.0, seed = 2, size = 150.0),
                    code("C", 430.0, 650.0, seed = 3, size = 150.0), code("D", 640.0, 660.0, seed = 4, size = 150.0),
                ),
                camera = { t -> Pose(530 + osc(90.0, 0.7, t) + osc(25.0, 2.3, t), 520 + osc(70.0, 0.55, t, 0.4) + osc(20.0, 1.9, t), osc(0.04, 0.6, t)) },
                texture = Texture(amplitude = 0.12f), readout = 0.025, noiseAmp = 6,
            )
        }, frames = 150),
        Scenario("rolling-shutter-pan", {
            SimScene(codes = listOf(code()), camera = { t -> Pose(512 + osc(150.0, 1.2, t), 512 + osc(120.0, 0.9, t, 0.7)) }, readout = 0.025, noiseAmp = 4)
        }),
        // Like the field reports: hand translation the gyro cannot see (its fit tops out around R² 0.5-0.7) and vision
        // missing about 30% of frames, one or two at a time, in the middle of the motion.
        Scenario("handheld-misses", {
            SimScene(
                codes = listOf(code()),
                camera = { t -> Pose(512 + osc(140.0, 0.7, t) + osc(45.0, 1.3, t), 512 + osc(70.0, 0.5, t, 0.4) + osc(40.0, 1.1, t, 2.0)) },
                contrast = { t -> if (t > 1.0 && missed((t * 30).roundToInt())) 0.02 else 1.0 },
            )
        }, frames = 150, gyroHidden = { t -> osc(45.0, 1.3, t) to osc(40.0, 1.1, t, 2.0) }),
        // A sheet of small codes (QR modules finer than a tracking pixel) with gentle hand motion, like the field
        // report with 4-5 codes in view.
        Scenario("small-codes", {
            SimScene(
                codes = listOf(
                    code("A", 470.0, 430.0, seed = 1, size = 80.0), code("B", 560.0, 430.0, seed = 2, size = 80.0),
                    code("C", 470.0, 560.0, seed = 3, size = 80.0), code("D", 560.0, 560.0, seed = 4, size = 80.0),
                    code("E", 515.0, 680.0, seed = 5, size = 80.0),
                ),
                camera = { t -> Pose(515 + osc(30.0, 0.4, t) + osc(4.0, 2.1, t), 550 + osc(25.0, 0.3, t, 1.0) + osc(4.0, 1.7, t), osc(0.03, 0.35, t)) },
                texture = Texture(amplitude = 0.3f), readout = 0.02, noiseAmp = 5,
            )
        }, frames = 150),
        Scenario("two-codes", {
            SimScene(
                codes = listOf(code("A", 512.0, 380.0, seed = 1), code("B", 512.0, 680.0, seed = 2)),
                camera = { t -> Pose(512 + osc(100.0, 0.6, t), 530 + osc(60.0, 0.45, t)) },
            )
        }),
    )
}
