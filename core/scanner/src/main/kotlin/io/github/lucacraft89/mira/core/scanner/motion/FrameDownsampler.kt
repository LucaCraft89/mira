// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

/**
 * Builds the small upright luminance image the [MotionEstimator] works on, straight from a sensor-orientation
 * Y plane. Each output pixel averages a 2x2 sub-grid of its `factor x factor` source block (cheap and enough
 * to suppress aliasing for tracking).
 *
 * The output is *upright* (rotated by [rotationDegrees] clockwise, as `ImageInfo.rotationDegrees` defines), so its
 * pixel coordinates times `factor` are exactly the coordinates zxing-cpp reports positions in.
 */
object FrameDownsampler {
    fun uprightSize(cropWidth: Int, cropHeight: Int, rotationDegrees: Int, factor: Int): Pair<Int, Int> {
        val (w, h) = if (Math.floorMod(rotationDegrees, 180) == 90) cropHeight to cropWidth else cropWidth to cropHeight
        return (w / factor).coerceAtLeast(1) to (h / factor).coerceAtLeast(1)
    }

    /**
     * @param src Y plane bytes (row [rowStride] bytes apart, pixel stride 1)
     * @param cropLeft crop rectangle inside the plane, in sensor orientation
     * @param reuse optional output buffer to avoid allocation (must be large enough)
     */
    fun downsample(
        src: ByteArray,
        rowStride: Int,
        cropLeft: Int,
        cropTop: Int,
        cropWidth: Int,
        cropHeight: Int,
        rotationDegrees: Int,
        factor: Int,
        reuse: ByteArray? = null,
    ): GrayImage {
        require(factor >= 1) { "factor" }
        val rot = Math.floorMod(rotationDegrees, 360)
        require(rot % 90 == 0) { "rotation must be a multiple of 90" }
        val (ow, oh) = uprightSize(cropWidth, cropHeight, rot, factor)
        val out = reuse?.takeIf { it.size >= ow * oh } ?: ByteArray(ow * oh)
        val q1 = factor / 4
        val q3 = (factor * 3) / 4
        val offsets = if (factor >= 2) intArrayOf(q1, q3) else intArrayOf(0)

        for (dy in 0 until oh) {
            for (dx in 0 until ow) {
                var sum = 0
                var n = 0
                for (oy in offsets) {
                    for (ox in offsets) {
                        val ux = dx * factor + ox
                        val uy = dy * factor + oy
                        val sx: Int
                        val sy: Int
                        when (rot) {
                            0 -> { sx = ux; sy = uy }
                            90 -> { sx = uy; sy = cropHeight - 1 - ux }
                            180 -> { sx = cropWidth - 1 - ux; sy = cropHeight - 1 - uy }
                            else -> { sx = cropWidth - 1 - uy; sy = ux }
                        }
                        if (sx < 0 || sy < 0 || sx >= cropWidth || sy >= cropHeight) continue
                        sum += src[(cropTop + sy) * rowStride + cropLeft + sx].toInt() and 0xFF
                        n++
                    }
                }
                out[dy * ow + dx] = (if (n > 0) sum / n else 0).toByte()
            }
        }
        return GrayImage(out, ow, oh)
    }
}
