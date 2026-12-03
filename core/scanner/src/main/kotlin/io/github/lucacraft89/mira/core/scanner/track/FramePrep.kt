// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns a camera Y plane into what the tracker and decoder need, touching each source byte once:
 *  1. [copyCrop]: the crop rectangle, one bulk copy per row (this buffer is also what the decoder reads);
 *  2. [downsampleUpright]: an f x f box average in *sensor* orientation (sequential, cache friendly), followed by a
 *     rotation of the already small image to upright.
 *
 * The old path rotated while sampling the full-resolution plane, which strides across rows for 90° frames and was
 * the single most expensive step of the analysis loop.
 */
object FramePrep {
    /** Tracking image short edge we aim for: big enough for sub-pixel LK, small enough to stay ~1 ms. */
    const val TARGET_SHORT_EDGE = 320

    /** ceil(65536 / 9): x * RECIP_9 ushr 16 == x / 9 for 0 <= x < 9 * 256 + 9. */
    private const val RECIP_9 = 7282

    fun factorFor(cropWidth: Int, cropHeight: Int, target: Int = TARGET_SHORT_EDGE): Int =
        max(1, (minOf(cropWidth, cropHeight).toFloat() / target).roundToInt())

    fun uprightSize(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> =
        if (Math.floorMod(rotationDegrees, 180) == 90) height to width else width to height

    /** Copies the crop out of a Y plane given as a [ByteBuffer] (CameraX). [out] must hold width * height bytes. */
    fun copyCrop(src: ByteBuffer, rowStride: Int, left: Int, top: Int, width: Int, height: Int, out: ByteArray) {
        val dup = src.duplicate()
        for (row in 0 until height) {
            dup.position((top + row) * rowStride + left)
            dup.get(out, row * width, width)
        }
    }

    /** Same as the [ByteBuffer] overload, for planes already in an array (tests, simulators). */
    fun copyCrop(src: ByteArray, rowStride: Int, left: Int, top: Int, width: Int, height: Int, out: ByteArray) {
        for (row in 0 until height) System.arraycopy(src, (top + row) * rowStride + left, out, row * width, width)
    }

    /**
     * Box-downsamples a tightly packed crop by [factor] and rotates it clockwise by [rotationDegrees] to upright.
     * Pixel (x, y) of the result covers upright crop pixels [x*f, (x+1)*f) x [y*f, (y+1)*f).
     *
     * @param scratch reusable buffer for the intermediate (sensor orientation) image
     * @param out reusable output buffer
     */
    fun downsampleUpright(
        crop: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        factor: Int,
        scratch: ByteArray? = null,
        out: ByteArray? = null,
    ): GrayImage {
        require(factor >= 1) { "factor" }
        val rot = Math.floorMod(rotationDegrees, 360)
        require(rot % 90 == 0) { "rotation must be a multiple of 90" }
        val sw = max(1, width / factor)
        val sh = max(1, height / factor)
        val small = if (rot == 0) out.sized(sw * sh) else scratch.sized(sw * sh)
        // Leftover rows/columns (size not a multiple of the factor) are dropped on the side that becomes the far
        // (right/bottom) upright edge, so small pixel x maps to upright pixels [x*f, (x+1)*f) exactly.
        val offX = if (rot == 180 || rot == 270) width - sw * factor else 0
        val offY = if (rot == 90 || rot == 180) height - sh * factor else 0
        box(crop, width, offX, offY, sw, sh, factor, small)
        if (rot == 0) return GrayImage(small, sw, sh)
        val (ow, oh) = uprightSize(sw, sh, rot)
        val dst = out.sized(ow * oh)
        rotate(small, sw, sh, rot, dst)
        return GrayImage(dst, ow, oh)
    }

    private fun ByteArray?.sized(n: Int): ByteArray = this?.takeIf { it.size >= n } ?: ByteArray(n)

    private fun box(src: ByteArray, stride: Int, offX: Int, offY: Int, sw: Int, sh: Int, f: Int, dst: ByteArray) {
        if (f == 1) {
            for (y in 0 until sh) System.arraycopy(src, (y + offY) * stride + offX, dst, y * sw, sw)
            return
        }
        if (f == 2) {
            for (oy in 0 until sh) {
                var i0 = (offY + 2 * oy) * stride + offX
                var i1 = i0 + stride
                var o = oy * sw
                for (ox in 0 until sw) {
                    val v = (src[i0].toInt() and 0xFF) + (src[i0 + 1].toInt() and 0xFF) +
                        (src[i1].toInt() and 0xFF) + (src[i1 + 1].toInt() and 0xFF)
                    dst[o++] = ((v + 2) shr 2).toByte()
                    i0 += 2
                    i1 += 2
                }
            }
            return
        }
        if (f == 3) {
            for (oy in 0 until sh) {
                var i0 = (offY + 3 * oy) * stride + offX
                var i1 = i0 + stride
                var i2 = i1 + stride
                var o = oy * sw
                for (ox in 0 until sw) {
                    val v = (src[i0].toInt() and 0xFF) + (src[i0 + 1].toInt() and 0xFF) + (src[i0 + 2].toInt() and 0xFF) +
                        (src[i1].toInt() and 0xFF) + (src[i1 + 1].toInt() and 0xFF) + (src[i1 + 2].toInt() and 0xFF) +
                        (src[i2].toInt() and 0xFF) + (src[i2 + 1].toInt() and 0xFF) + (src[i2 + 2].toInt() and 0xFF)
                    dst[o++] = (((v + 4) * RECIP_9) ushr 16).toByte() // (v + 4) / 9 without a division
                    i0 += 3
                    i1 += 3
                    i2 += 3
                }
            }
            return
        }
        val acc = IntArray(sw)
        val n = f * f
        val half = n / 2
        for (oy in 0 until sh) {
            acc.fill(0)
            for (dy in 0 until f) {
                var i = (offY + oy * f + dy) * stride + offX
                for (ox in 0 until sw) {
                    var s = 0
                    for (dx in 0 until f) s += src[i + dx].toInt() and 0xFF
                    acc[ox] += s
                    i += f
                }
            }
            val o = oy * sw
            for (ox in 0 until sw) dst[o + ox] = ((acc[ox] + half) / n).toByte()
        }
    }

    /** Clockwise rotation of a small image (same convention as `ImageInfo.rotationDegrees`). */
    private fun rotate(src: ByteArray, w: Int, h: Int, rot: Int, dst: ByteArray) {
        when (rot) {
            90 -> { // upright (x, y) <- sensor (y, h - 1 - x); upright width = h
                for (sy in 0 until h) {
                    val ux = h - 1 - sy
                    var i = sy * w
                    for (sx in 0 until w) dst[sx * h + ux] = src[i++]
                }
            }
            180 -> {
                val n = w * h
                for (i in 0 until n) dst[n - 1 - i] = src[i]
            }
            else -> { // 270: upright (x, y) <- sensor (w - 1 - y, x); upright width = h
                for (sy in 0 until h) {
                    var i = sy * w
                    for (sx in 0 until w) dst[(w - 1 - sx) * h + sy] = src[i++]
                }
            }
        }
    }
}
