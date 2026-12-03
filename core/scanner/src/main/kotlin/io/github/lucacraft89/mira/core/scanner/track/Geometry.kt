// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** 8-bit luminance image, tightly packed (stride == width). */
class GrayImage(val data: ByteArray, val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "empty image" }
        require(data.size >= width * height) { "data too small for ${width}x$height" }
    }
}

/**
 * Similarity transform of the plane: x' = a*x - b*y + tx ; y' = b*x + a*y + ty.
 * scale = hypot(a, b), rotation = atan2(b, a).
 */
data class Similarity(val a: Float, val b: Float, val tx: Float, val ty: Float) {
    val scale: Float get() = hypot(a, b)
    val rotation: Float get() = atan2(b, a)

    fun applyX(x: Float, y: Float): Float = a * x - b * y + tx
    fun applyY(x: Float, y: Float): Float = b * x + a * y + ty
    fun apply(p: Point): Point = Point(applyX(p.x, p.y), applyY(p.x, p.y))
    fun apply(quad: List<Point>): List<Point> = quad.map(::apply)

    /** This transform followed by [next]. */
    infix fun then(next: Similarity): Similarity = Similarity(
        a = next.a * a - next.b * b,
        b = next.b * a + next.a * b,
        tx = next.a * tx - next.b * ty + next.tx,
        ty = next.b * tx + next.a * ty + next.ty,
    )

    fun inverse(): Similarity {
        val d = a * a + b * b
        require(d > 0f) { "singular similarity" }
        val ia = a / d
        val ib = -b / d
        return Similarity(ia, ib, -(ia * tx - ib * ty), -(ib * tx + ia * ty))
    }

    /** The same motion expressed in a pixel grid [k] times finer (x_fine = k * x_coarse). */
    fun rescaled(k: Float): Similarity = Similarity(a, b, tx * k, ty * k)

    /**
     * A fraction [f] of this (small) motion, for extrapolating between frames: linear in the parameters, exact for
     * pure translations and accurate to first order for the small rotations/scales of one frame interval.
     */
    fun fraction(f: Float): Similarity = Similarity(1f + (a - 1f) * f, b * f, tx * f, ty * f)

    /** Extra translation after this transform. */
    fun translated(dx: Float, dy: Float) = Similarity(a, b, tx + dx, ty + dy)

    val isFinite: Boolean get() = a.isFinite() && b.isFinite() && tx.isFinite() && ty.isFinite()

    companion object {
        val IDENTITY = Similarity(1f, 0f, 0f, 0f)

        /** Rotation by [angle] and scale [scale] about ([cx], [cy]), then a shift by ([dx], [dy]). */
        fun aboutPoint(cx: Float, cy: Float, angle: Float, scale: Float, dx: Float, dy: Float): Similarity {
            val a = scale * cos(angle)
            val b = scale * sin(angle)
            return Similarity(a, b, cx + dx - (a * cx - b * cy), cy + dy - (b * cx + a * cy))
        }
    }
}

internal object Quads {
    fun centroid(q: List<Point>): Point {
        var x = 0f
        var y = 0f
        for (p in q) { x += p.x; y += p.y }
        return Point(x / q.size, y / q.size)
    }

    fun centroidDistance(a: List<Point>, b: List<Point>): Float {
        val ca = centroid(a)
        val cb = centroid(b)
        return hypot(ca.x - cb.x, ca.y - cb.y)
    }

    /** Square root of the quad's area (shoelace): its mean side length. */
    fun side(q: List<Point>): Float {
        var s = 0f
        for (i in q.indices) {
            val p = q[i]
            val n = q[(i + 1) % q.size]
            s += p.x * n.y - n.x * p.y
        }
        return kotlin.math.sqrt(kotlin.math.abs(s) / 2f)
    }

    fun lerp(a: List<Point>, b: List<Point>, f: Float): List<Point> =
        a.indices.map { Point(a[it].x + (b[it].x - a[it].x) * f, a[it].y + (b[it].y - a[it].y) * f) }

    fun scale(q: List<Point>, k: Float): List<Point> = q.map { Point(it.x * k, it.y * k) }
}
