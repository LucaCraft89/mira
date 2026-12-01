// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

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
 * scale = hypot(a,b), rotation = atan2(b,a).
 */
data class Similarity(val a: Float, val b: Float, val tx: Float, val ty: Float) {
    val scale: Float get() = hypot(a, b)
    val rotation: Float get() = atan2(b, a)

    fun applyX(x: Float, y: Float): Float = a * x - b * y + tx
    fun applyY(x: Float, y: Float): Float = b * x + a * y + ty

    fun apply(x: Float, y: Float): Pair<Float, Float> = Pair(applyX(x, y), applyY(x, y))

    /** This transform followed by [next]. */
    infix fun then(next: Similarity): Similarity = Similarity(
        a = next.a * a - next.b * b,
        b = next.b * a + next.a * b,
        tx = next.a * tx - next.b * ty + next.tx,
        ty = next.b * tx + next.a * ty + next.ty,
    )

    /** Inverse transform; throws if the scale is zero. */
    fun inverse(): Similarity {
        val d = a * a + b * b
        require(d > 0f) { "singular similarity" }
        val ia = a / d
        val ib = -b / d
        return Similarity(ia, ib, -(ia * tx - ib * ty), -(ib * tx + ia * ty))
    }

    companion object {
        val IDENTITY = Similarity(1f, 0f, 0f, 0f)

        fun fromScaleRotation(scale: Float, rotationRad: Float, tx: Float, ty: Float): Similarity =
            Similarity(scale * cos(rotationRad), scale * sin(rotationRad), tx, ty)
    }
}

data class MotionResult(val transform: Similarity, val confidence: Float, val inliers: Int)
