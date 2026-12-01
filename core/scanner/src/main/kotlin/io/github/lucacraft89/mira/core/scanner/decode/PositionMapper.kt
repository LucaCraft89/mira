// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Maps zxing-cpp corner positions to viewfinder pixels.
 *
 * Assumption (to verify on a device, see docs/VERIFY_ON_DEVICE.md): zxing-cpp reports positions in the
 * coordinate system of the *cropped and rotated-upright* image, i.e. of size
 * `rotatedSize(cropW, cropH, rotation)`. Because preview and analysis share one CameraX ViewPort, that
 * upright crop covers exactly the same field of view as the viewfinder, so mapping is a pure scale.
 */
object PositionMapper {
    fun rotatedSize(cropWidth: Int, cropHeight: Int, rotationDegrees: Int): Pair<Int, Int> =
        if (Math.floorMod(rotationDegrees, 180) == 90) cropHeight to cropWidth else cropWidth to cropHeight

    fun toViewCorners(
        corners: List<Point>,
        cropWidth: Int,
        cropHeight: Int,
        rotationDegrees: Int,
        viewWidth: Float,
        viewHeight: Float,
    ): List<Point> {
        val (rw, rh) = rotatedSize(cropWidth, cropHeight, rotationDegrees)
        val sx = viewWidth / rw
        val sy = viewHeight / rh
        return corners.map { Point(it.x * sx, it.y * sy) }
    }

    /** Same as [toViewCorners] for corners already in the upright crop space of size [uprightWidth] x [uprightHeight]. */
    fun scaleToView(corners: List<Point>, uprightWidth: Int, uprightHeight: Int, viewWidth: Float, viewHeight: Float): List<Point> {
        val sx = viewWidth / uprightWidth
        val sy = viewHeight / uprightHeight
        return corners.map { Point(it.x * sx, it.y * sy) }
    }

    /** Side length of the code as a fraction of the shorter frame edge (geometric mean of the quad's area). */
    fun sizeFraction(corners: List<Point>, frameWidth: Int, frameHeight: Int): Float {
        if (corners.size != 4) return 0f
        val area = polygonArea(corners)
        val side = sqrt(area.toDouble()).toFloat()
        val minEdge = min(frameWidth, frameHeight).coerceAtLeast(1)
        return side / minEdge
    }

    /** Longest edge, used to sanity-check degenerate quads. */
    fun longestEdge(corners: List<Point>): Float =
        corners.indices.maxOfOrNull { i ->
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            hypot(a.x - b.x, a.y - b.y)
        } ?: 0f

    private fun polygonArea(p: List<Point>): Float {
        var sum = 0f
        for (i in p.indices) {
            val a = p[i]
            val b = p[(i + 1) % p.size]
            sum += a.x * b.y - b.x * a.y
        }
        return kotlin.math.abs(sum) / 2f
    }
}
