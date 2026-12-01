// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Camera-frame conventions used throughout: x right, y down, z forward (out of the lens) in the *upright* image,
 * right-handed. Rotation vectors are the rotation of the camera itself.
 *
 * Android sensor frame: x right, y up (towards the top edge), z out of the screen, for the device's natural
 * orientation. The back camera looks along -z.
 */
object AxisMapping {
    /**
     * Maps a rotation vector from the device sensor frame to the upright back-camera frame for a display
     * rotation (`Surface.ROTATION_0..3` = 0..3). Returns (about x, about y, about z) of the camera.
     */
    fun deviceToCamera(device: DoubleArray, displayRotation: Int): DoubleArray {
        // Columns of the camera axes expressed in device coordinates.
        val ex: DoubleArray
        val ey: DoubleArray
        when (Math.floorMod(displayRotation, 4)) {
            1 -> { ex = doubleArrayOf(0.0, -1.0, 0.0); ey = doubleArrayOf(-1.0, 0.0, 0.0) }
            2 -> { ex = doubleArrayOf(-1.0, 0.0, 0.0); ey = doubleArrayOf(0.0, 1.0, 0.0) }
            3 -> { ex = doubleArrayOf(0.0, 1.0, 0.0); ey = doubleArrayOf(1.0, 0.0, 0.0) }
            else -> { ex = doubleArrayOf(1.0, 0.0, 0.0); ey = doubleArrayOf(0.0, -1.0, 0.0) }
        }
        val ez = doubleArrayOf(0.0, 0.0, -1.0)
        return doubleArrayOf(dot(device, ex), dot(device, ey), dot(device, ez))
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

/** Pinhole intrinsics in viewfinder pixels (square pixels, principal point at [cx], [cy]). */
data class Intrinsics(val focalPx: Float, val cx: Float, val cy: Float)

/** Per-axis gains applied to the camera rotation (learned by [GyroCalibrator]; 1 = trust the gyro). */
data class RotationGains(val x: Float = 1f, val y: Float = 1f, val roll: Float = 1f)

object InertialModel {
    /**
     * Where scene points seen at [points] will appear after the camera rotated by [camera] (rotation vector in the
     * camera frame, rad). Pure-rotation homography: the ray is rotated by the inverse camera rotation and reprojected.
     * Returns null if a point would leave the front hemisphere (absurd rotation).
     */
    fun rotateScene(
        points: List<Point>,
        camera: DoubleArray,
        intrinsics: Intrinsics,
        gains: RotationGains = RotationGains(),
    ): List<Point>? {
        val tx = camera[0] * gains.x
        val ty = camera[1] * gains.y
        val tz = camera[2] * gains.roll
        val angle = sqrt(tx * tx + ty * ty + tz * tz)
        if (angle < 1e-9) return points
        val f = intrinsics.focalPx.toDouble()
        // Rodrigues: rotation matrix of the camera, then use its transpose (inverse) on scene rays.
        val kx = tx / angle; val ky = ty / angle; val kz = tz / angle
        val c = cos(angle); val s = sin(angle); val v = 1 - c
        val r00 = c + kx * kx * v; val r01 = kx * ky * v - kz * s; val r02 = kx * kz * v + ky * s
        val r10 = ky * kx * v + kz * s; val r11 = c + ky * ky * v; val r12 = ky * kz * v - kx * s
        val r20 = kz * kx * v - ky * s; val r21 = kz * ky * v + kx * s; val r22 = c + kz * kz * v
        val out = ArrayList<Point>(points.size)
        for (p in points) {
            val rx = (p.x - intrinsics.cx) / f
            val ry = (p.y - intrinsics.cy) / f
            val rz = 1.0
            // r' = R^T r
            val nx = r00 * rx + r10 * ry + r20 * rz
            val ny = r01 * rx + r11 * ry + r21 * rz
            val nz = r02 * rx + r12 * ry + r22 * rz
            if (nz < 0.1) return null
            out += Point((intrinsics.cx + f * nx / nz).toFloat(), (intrinsics.cy + f * ny / nz).toFloat())
        }
        return out
    }

    /**
     * The whole-image similarity (in the intrinsics' pixel space) that a camera rotation produces: shift of the
     * centre plus in-plane rotation about it. Used when vision cannot measure the motion. [camera] must already
     * include any learned gains.
     */
    fun similarityFor(camera: DoubleArray, intrinsics: Intrinsics): io.github.lucacraft89.mira.core.scanner.motion.Similarity? {
        val c = Point(intrinsics.cx, intrinsics.cy)
        val moved = rotateScene(listOf(c), camera, intrinsics)?.first() ?: return null
        val phi = -camera[2]
        val a = cos(phi).toFloat()
        val b = sin(phi).toFloat()
        val shiftX = moved.x - c.x
        val shiftY = moved.y - c.y
        return io.github.lucacraft89.mira.core.scanner.motion.Similarity(
            a, b,
            c.x + shiftX - (a * c.x - b * c.y),
            c.y + shiftY - (b * c.x + a * c.y),
        )
    }

    /** Image-centre shift (px) and in-plane scene rotation (rad) predicted for a camera rotation, with unit gains. */
    fun centreMotion(camera: DoubleArray, intrinsics: Intrinsics): Triple<Float, Float, Float> {
        val c = Point(intrinsics.cx, intrinsics.cy)
        val moved = rotateScene(listOf(c), camera, intrinsics)?.first() ?: return Triple(0f, 0f, 0f)
        return Triple(moved.x - c.x, moved.y - c.y, (-camera[2]).toFloat())
    }
}
