// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.overlay

import io.github.lucacraft89.mira.core.scanner.tracker.Point

/** 2D affine map: x' = a x + b y + c ; y' = d x + e y + f. Pure, so the coordinate chain can be unit tested. */
data class Affine(
    val a: Float, val b: Float, val c: Float,
    val d: Float, val e: Float, val f: Float,
) {
    fun mapX(x: Float, y: Float) = a * x + b * y + c
    fun mapY(x: Float, y: Float) = d * x + e * y + f
    fun map(p: Point) = Point(mapX(p.x, p.y), mapY(p.x, p.y))

    /** This map followed by [next]. */
    infix fun then(next: Affine) = Affine(
        a = next.a * a + next.b * d, b = next.a * b + next.b * e, c = next.a * c + next.b * f + next.c,
        d = next.d * a + next.e * d, e = next.d * b + next.e * e, f = next.d * c + next.e * f + next.f,
    )

    /** Null for a singular map. */
    fun inverse(): Affine? {
        val det = a * e - b * d
        if (kotlin.math.abs(det) < 1e-12f) return null
        val ia = e / det
        val ib = -b / det
        val id = -d / det
        val ie = a / det
        return Affine(ia, ib, -(ia * c + ib * f), id, ie, -(id * c + ie * f))
    }

    /** Mean scale factor (sqrt of |det|). */
    val scale: Float get() = kotlin.math.sqrt(kotlin.math.abs(a * e - b * d))

    companion object {
        val IDENTITY = Affine(1f, 0f, 0f, 0f, 1f, 0f)

        fun scale(sx: Float, sy: Float = sx) = Affine(sx, 0f, 0f, 0f, sy, 0f)

        /** From `android.graphics.Matrix.getValues` (row-major 3x3: scaleX, skewX, transX, skewY, scaleY, transY, ...). */
        fun fromMatrixValues(v: FloatArray) = Affine(v[0], v[1], v[2], v[3], v[4], v[5])
    }
}

/** Geometry between the upright analysis crop (what zxing reports) and camera buffers. */
object UprightGeometry {
    /**
     * Upright crop pixel -> analysis *buffer* pixel. The crop is [cropWidth] x [cropHeight] in sensor orientation at
     * ([cropLeft], [cropTop]); the upright image is that crop rotated clockwise by [rotationDegrees].
     */
    fun uprightToBuffer(rotationDegrees: Int, cropWidth: Int, cropHeight: Int, cropLeft: Int, cropTop: Int): Affine {
        val w = cropWidth.toFloat()
        val h = cropHeight.toFloat()
        val l = cropLeft.toFloat()
        val t = cropTop.toFloat()
        return when (Math.floorMod(rotationDegrees, 360)) {
            90 -> Affine(0f, 1f, l, -1f, 0f, h + t)
            180 -> Affine(-1f, 0f, w + l, 0f, -1f, h + t)
            270 -> Affine(0f, -1f, w + l, 1f, 0f, t)
            else -> Affine(1f, 0f, l, 0f, 1f, t)
        }
    }

    /**
     * Upright analysis crop px -> preview buffer px for one preview frame, via sensor space:
     * upright -> analysis buffer -> sensor -> preview buffer. Null when the analysis transform is singular.
     */
    fun uprightToPreviewBuffer(
        uprightToAnalysisBuffer: Affine,
        analysisSensorToBuffer: Affine,
        previewSensorToBuffer: Affine,
    ): Affine? {
        val bufferToSensor = analysisSensorToBuffer.inverse() ?: return null
        return uprightToAnalysisBuffer then bufferToSensor then previewSensorToBuffer
    }

    /**
     * Viewfinder px -> preview buffer px for one preview frame, via sensor space:
     * view -> upright (divide by [viewPerUpright]) -> analysis buffer -> sensor -> preview buffer.
     * Null when the analysis sensor-to-buffer transform is singular.
     */
    fun viewToPreviewBuffer(
        viewPerUpright: Float,
        uprightToAnalysisBuffer: Affine,
        analysisSensorToBuffer: Affine,
        previewSensorToBuffer: Affine,
    ): Affine? {
        val bufferToSensor = analysisSensorToBuffer.inverse() ?: return null
        return Affine.scale(1f / viewPerUpright) then uprightToAnalysisBuffer then bufferToSensor then previewSensorToBuffer
    }
}
