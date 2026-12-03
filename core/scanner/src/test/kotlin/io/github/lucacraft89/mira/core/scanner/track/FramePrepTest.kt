// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.track

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class FramePrepTest {
    /** Reference: rotate the full crop to upright, then average f x f blocks from the top-left. */
    private fun reference(crop: ByteArray, w: Int, h: Int, rot: Int, f: Int): GrayImage {
        val (uw, uh) = FramePrep.uprightSize(w, h, rot)
        val up = ByteArray(uw * uh)
        for (sy in 0 until h) for (sx in 0 until w) {
            val (ux, uy) = when (rot) {
                90 -> (h - 1 - sy) to sx
                180 -> (w - 1 - sx) to (h - 1 - sy)
                270 -> sy to (w - 1 - sx)
                else -> sx to sy
            }
            up[uy * uw + ux] = crop[sy * w + sx]
        }
        val ow = uw / f
        val oh = uh / f
        val out = ByteArray(ow * oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            var s = 0
            for (j in 0 until f) for (i in 0 until f) s += up[(y * f + j) * uw + x * f + i].toInt() and 0xFF
            out[y * ow + x] = ((s + f * f / 2) / (f * f)).toByte()
        }
        return GrayImage(out, ow, oh)
    }

    @Test fun downsampleMatchesRotateThenAverageForEveryRotationAndFactor() {
        // Odd sizes: the remainder must be dropped on the far upright edge, not the near one.
        val w = 37
        val h = 23
        val crop = ByteArray(w * h) { ((it * 37 + it / w * 11) % 251).toByte() }
        for (rot in listOf(0, 90, 180, 270)) for (f in 1..4) {
            val got = FramePrep.downsampleUpright(crop, w, h, rot, f)
            val want = reference(crop, w, h, rot, f)
            assertEquals("rot $rot f $f width", want.width, got.width)
            assertEquals("rot $rot f $f height", want.height, got.height)
            assertArrayEquals("rot $rot f $f", want.data, got.data.copyOf(want.width * want.height))
        }
    }

    @Test fun everyBoxSumRoundsLikeAnIntegerDivision() {
        // The 3x3 fast path divides by multiplication; check every attainable 9-pixel sum.
        for (sum in 0..9 * 255) {
            val crop = ByteArray(9) { i -> (sum / 9 + if (i < sum % 9) 1 else 0).toByte() }
            val got = FramePrep.downsampleUpright(crop, 3, 3, 0, 3).data[0].toInt() and 0xFF
            assertEquals("sum $sum", (sum + 4) / 9, got)
        }
    }

    @Test fun copyCropFromBufferAndArrayAgree() {
        val stride = 20
        val plane = ByteArray(stride * 10) { it.toByte() }
        val a = ByteArray(6 * 4)
        val b = ByteArray(6 * 4)
        FramePrep.copyCrop(plane, stride, 3, 2, 6, 4, a)
        FramePrep.copyCrop(ByteBuffer.wrap(plane), stride, 3, 2, 6, 4, b)
        assertArrayEquals(a, b)
        assertEquals(2 * stride + 3, a[0].toInt() and 0xFF)
        assertEquals(5 * stride + 8, a[23].toInt() and 0xFF)
    }

    @Test fun factorAimsAtA320PxShortEdge() {
        assertEquals(2, FramePrep.factorFor(1280, 576))  // 720p stream cropped to a tall screen
        assertEquals(3, FramePrep.factorFor(1920, 864))  // 1080p
        assertEquals(1, FramePrep.factorFor(640, 300))
        assertEquals(8, FramePrep.factorFor(3264, 2448)) // even an uncapped stream stays cheap to track
    }
}
