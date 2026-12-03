// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.sim

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/**
 * Deterministic synthetic camera for end-to-end tracking tests. A textured world plane (background) and QR-like codes
 * are rendered through a scripted camera pose into a *sensor-orientation* Y plane with row padding and a crop, exactly
 * the shape CameraX hands the analyzer. Ground truth (code corners in upright crop pixels) is known for any time, so
 * tracking error can be measured instead of eyeballed.
 *
 * Pose model: the world point [Pose.centre] is seen at the image centre, scaled by [Pose.scale] and rotated by
 * [Pose.angle]:  img = c + scale * R(angle) * (world - centre).
 */
data class Pose(val cx: Double, val cy: Double, val angle: Double = 0.0, val scale: Double = 1.0)

/** World-space square code. [parallax] multiplies the camera's pan for this code (a nearer plane moves faster). */
class SimCode(
    val text: String,
    val worldX: Double,
    val worldY: Double,
    val size: Double,
    seed: Int,
    val parallax: Double = 1.0,
    /** Independent motion of the code itself in world units (an object moved by hand), as a function of seconds. */
    val ownMotion: (Double) -> Pair<Double, Double> = { 0.0 to 0.0 },
) {
    val modules = 25
    private val quiet = 2
    private val total = modules + 2 * quiet
    private val bits = BooleanArray(modules * modules)

    init {
        val r = Random(seed)
        for (i in bits.indices) bits[i] = r.nextBoolean()
        fun finder(ox: Int, oy: Int) {
            for (y in 0 until 7) for (x in 0 until 7) {
                // Finder pattern: black outer ring, white ring, black 3x3 centre.
                val ring = maxOf(kotlin.math.abs(x - 3), kotlin.math.abs(y - 3))
                bits[(oy + y) * modules + ox + x] = ring != 2
            }
        }
        finder(0, 0); finder(modules - 7, 0); finder(0, modules - 7)
    }

    /** Luma at code-local coordinates u, v in [0, 1) (including the quiet zone), or -1 outside the code. */
    fun lumaAt(u: Double, v: Double): Int {
        if (u < 0 || v < 0 || u >= 1 || v >= 1) return -1
        val mx = (u * total).toInt() - quiet
        val my = (v * total).toInt() - quiet
        if (mx < 0 || my < 0 || mx >= modules || my >= modules) return 235
        return if (bits[my * modules + mx]) 25 else 235
    }

    /** Pose of this code's plane at time [t] given the camera pose. */
    fun poseFor(camera: Pose, t: Double, cameraAtStart: Pose): Pose {
        val (ox, oy) = ownMotion(t)
        // Parallax: the code's apparent pan is [parallax] times the camera's pan since the start.
        val px = cameraAtStart.cx + (camera.cx - cameraAtStart.cx) * parallax - ox
        val py = cameraAtStart.cy + (camera.cy - cameraAtStart.cy) * parallax - oy
        return Pose(px, py, camera.angle, camera.scale)
    }

    /** Corner order matches zxing: top-left, top-right, bottom-right, bottom-left (code-local). */
    fun worldCorners(): List<Pair<Double, Double>> {
        val h = size / 2
        return listOf(worldX - h to worldY - h, worldX + h to worldY - h, worldX + h to worldY + h, worldX - h to worldY + h)
    }
}

/** Procedural, tileable background texture (value noise octaves plus random blocks), 8-bit. */
class Texture(val size: Int = 1024, seed: Int = 7, amplitude: Float = 1f) {
    val data = ByteArray(size * size)

    init {
        val r = Random(seed)
        val acc = FloatArray(size * size)
        for ((cell, amp) in listOf(128 to 60f, 32 to 45f, 8 to 30f, 4 to 15f)) {
            val n = size / cell
            val grid = FloatArray(n * n) { r.nextFloat() * 2f - 1f }
            for (y in 0 until size) {
                val gy = y.toFloat() / cell
                val y0 = gy.toInt() % n
                val y1 = (y0 + 1) % n
                val fy = smooth(gy - floor(gy))
                for (x in 0 until size) {
                    val gx = x.toFloat() / cell
                    val x0 = gx.toInt() % n
                    val x1 = (x0 + 1) % n
                    val fx = smooth(gx - floor(gx))
                    val a = grid[y0 * n + x0] + (grid[y0 * n + x1] - grid[y0 * n + x0]) * fx
                    val b = grid[y1 * n + x0] + (grid[y1 * n + x1] - grid[y1 * n + x0]) * fx
                    acc[y * size + x] += (a + (b - a) * fy) * amp
                }
            }
        }
        repeat(220) {
            val w = 6 + r.nextInt(40)
            val h = 6 + r.nextInt(40)
            val x0 = r.nextInt(size)
            val y0 = r.nextInt(size)
            val v = if (r.nextBoolean()) 60f else -60f
            for (y in y0 until y0 + h) for (x in x0 until x0 + w) acc[(y % size) * size + (x % size)] += v
        }
        for (i in acc.indices) data[i] = (128f + acc[i] * amplitude).toInt().coerceIn(0, 255).toByte()
    }

    private fun smooth(t: Float) = t * t * (3 - 2 * t)

    fun sample(x: Double, y: Double): Int {
        val fx = x - floor(x)
        val fy = y - floor(y)
        val ix = Math.floorMod(floor(x).toInt(), size)
        val iy = Math.floorMod(floor(y).toInt(), size)
        val ix1 = (ix + 1) % size
        val iy1 = (iy + 1) % size
        val a = data[iy * size + ix].toInt() and 0xFF
        val b = data[iy * size + ix1].toInt() and 0xFF
        val c = data[iy1 * size + ix].toInt() and 0xFF
        val d = data[iy1 * size + ix1].toInt() and 0xFF
        val top = a + (b - a) * fx
        val bot = c + (d - c) * fx
        return (top + (bot - top) * fy).toInt()
    }
}

/** Layout of the simulated camera buffer: a padded Y plane with a crop, rotated 90° to upright (portrait phone). */
data class SimSensor(
    val planeWidth: Int = 1280,
    val planeHeight: Int = 720,
    val rowStride: Int = 1344,
    val cropLeft: Int = 0,
    val cropTop: Int = 72,
    val cropWidth: Int = 1280,
    val cropHeight: Int = 576,
    val rotation: Int = 90,
) {
    val uprightWidth get() = if (rotation % 180 == 90) cropHeight else cropWidth
    val uprightHeight get() = if (rotation % 180 == 90) cropWidth else cropHeight
}

class SimScene(
    val sensor: SimSensor = SimSensor(),
    val codes: List<SimCode>,
    val camera: (Double) -> Pose,
    val texture: Texture = Texture(),
    /** Exposure for motion blur, seconds; 0 = sharp. Blur is rendered by averaging [blurSamples] poses. */
    val exposure: (Double) -> Double = { 0.0 },
    private val blurSamples: Int = 4,
    /** Image contrast (1 = normal, near 0 = washed out / fogged, which defeats vision). */
    val contrast: (Double) -> Double = { 1.0 },
    private val noiseSeed: Int = 3,
    /**
     * Rolling shutter: sensor row r of the plane starts exposing `readout * r / planeHeight` s after the frame
     * timestamp. Real phones read out in ~10-30 ms; it shears and stretches moving images, which a similarity model
     * cannot describe exactly.
     */
    val readout: Double = 0.0,
    /** Sensor noise amplitude (uniform, +-), full-resolution grey levels. */
    private val noiseAmp: Int = 2,
) {
    private val start = camera(0.0)
    private val noise = Random(noiseSeed)
    private val acc = IntArray(sensor.cropWidth * sensor.cropHeight)

    /** Renders the frame at [t] seconds into a fresh Y plane (sensor orientation, padded rows). */
    fun render(t: Double, plane: ByteArray = ByteArray(sensor.rowStride * sensor.planeHeight)): ByteArray {
        val exp = exposure(t)
        val n = if (exp > 0) blurSamples else 1
        acc.fill(0)
        for (k in 0 until n) {
            // Frame timestamps mark the start of exposure (Android SENSOR_TIMESTAMP).
            val tk = if (n == 1) t else t + exp * k / (n - 1)
            renderInto(tk)
        }
        val s = sensor
        val k = contrast(t)
        for (sy in 0 until s.cropHeight) {
            val row = (s.cropTop + sy) * s.rowStride + s.cropLeft
            for (sx in 0 until s.cropWidth) {
                val v = (128 + (acc[sy * s.cropWidth + sx] / n - 128) * k).toInt() + (noise.nextInt(2 * noiseAmp + 1) - noiseAmp)
                plane[row + sx] = v.coerceIn(0, 255).toByte()
            }
        }
        return plane
    }

    private fun renderInto(t0: Double) {
        val s = sensor
        val cw = s.uprightWidth / 2.0
        val ch = s.uprightHeight / 2.0
        var cam = camera(t0)
        var codePoses = codes.map { it.poseFor(cam, t0, start) }
        var inv = inverse(cam)
        var codeInv = codePoses.map { inverse(it) }
        for (sy in 0 until s.cropHeight) {
            if (readout > 0) {
                val t = t0 + rowDelay(sy)
                cam = camera(t)
                codePoses = codes.map { it.poseFor(cam, t, start) }
                inv = inverse(cam)
                codeInv = codePoses.map { inverse(it) }
            }
            for (sx in 0 until s.cropWidth) {
                val (ux, uy) = sensorToUpright(sx, sy)
                val dx = ux + 0.5 - cw
                val dy = uy + 0.5 - ch
                var v = -1
                for (i in codes.indices) {
                    val c = codes[i]
                    val ci = codeInv[i]
                    val wx = ci[0] * dx - ci[1] * dy + codePoses[i].cx
                    val wy = ci[1] * dx + ci[0] * dy + codePoses[i].cy
                    v = c.lumaAt((wx - (c.worldX - c.size / 2)) / c.size, (wy - (c.worldY - c.size / 2)) / c.size)
                    if (v >= 0) break
                }
                if (v < 0) {
                    val wx = inv[0] * dx - inv[1] * dy + cam.cx
                    val wy = inv[1] * dx + inv[0] * dy + cam.cy
                    v = texture.sample(wx, wy)
                }
                acc[sy * s.cropWidth + sx] += v
            }
        }
    }

    /** (cos, sin) / scale of the inverse rotation: world - centre = R(-a) (img - c) / s. */
    private fun inverse(p: Pose) = doubleArrayOf(cos(-p.angle) / p.scale, sin(-p.angle) / p.scale)

    private fun sensorToUpright(sx: Int, sy: Int): Pair<Int, Int> = when (Math.floorMod(sensor.rotation, 360)) {
        90 -> (sensor.cropHeight - 1 - sy) to sx
        180 -> (sensor.cropWidth - 1 - sx) to (sensor.cropHeight - 1 - sy)
        270 -> sy to (sensor.cropWidth - 1 - sx)
        else -> sx to sy
    }

    /** Readout delay of crop row [sy] (sensor orientation) after the frame timestamp. */
    private fun rowDelay(sy: Int): Double = readout * (sensor.cropTop + sy) / sensor.planeHeight

    /** Sensor crop row on which upright point ([ux], [uy]) lies. */
    private fun sensorRow(ux: Double, uy: Double): Int = when (Math.floorMod(sensor.rotation, 360)) {
        90 -> sensor.cropHeight - 1 - ux.toInt()
        180 -> sensor.cropHeight - 1 - uy.toInt()
        270 -> ux.toInt()
        else -> uy.toInt()
    }.coerceIn(0, sensor.cropHeight - 1)

    /** When the frame stamped [t] shows the scene: mid-exposure (a blurred code is seen at its blur centroid). */
    fun seenAt(t: Double): Double = t + exposure(t) / 2

    /**
     * Ground-truth corners (upright crop px) of every code in the frame stamped [t]: where each corner appears in
     * the image, i.e. at the time its own sensor row was exposed when there is a rolling shutter.
     */
    fun truth(frameT: Double): Map<String, List<Point>> {
        val base = seenAt(frameT)
        val cw = sensor.uprightWidth / 2.0
        val ch = sensor.uprightHeight / 2.0
        fun cornerAt(c: SimCode, idx: Int, t: Double): Pair<Double, Double> {
            val p = c.poseFor(camera(t), t, start)
            val co = cos(p.angle) * p.scale
            val si = sin(p.angle) * p.scale
            val (wx, wy) = c.worldCorners()[idx]
            val dx = wx - p.cx
            val dy = wy - p.cy
            return (cw + co * dx - si * dy) to (ch + si * dx + co * dy)
        }
        return codes.associate { c ->
            c.text to (0 until 4).map { i ->
                var (x, y) = cornerAt(c, i, base)
                if (readout > 0) repeat(2) { // fixed point: the row depends on the position
                    val q = cornerAt(c, i, base + rowDelay(sensorRow(x, y)))
                    x = q.first; y = q.second
                }
                Point(x.toFloat(), y.toFloat())
            }
        }
    }

    /** Image-space speed (upright px/s) of the scene at the image centre: drives blur / decode failure. */
    fun speedAt(frameT: Double): Double {
        val t = seenAt(frameT)
        val h = 0.002
        val a = camera(t)
        val b = camera(t + h)
        return kotlin.math.hypot(b.cx - a.cx, b.cy - a.cy) * a.scale / h
    }

    /** Whole code (with a small margin) is inside the upright frame. */
    fun fullyVisible(corners: List<Point>, margin: Float = 4f): Boolean =
        corners.all { it.x >= margin && it.y >= margin && it.x <= sensor.uprightWidth - margin && it.y <= sensor.uprightHeight - margin }
}
