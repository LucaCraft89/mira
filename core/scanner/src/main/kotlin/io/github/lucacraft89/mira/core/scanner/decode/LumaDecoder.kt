// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import zxingcpp.BarcodeReader
import java.nio.ByteBuffer

/**
 * A copied luminance crop in *sensor* orientation. Unlike an [ImageProxy] it can outlive the analysis callback,
 * which lets decoding run on its own thread while the analysis thread keeps tracking motion every frame.
 */
class LumaFrame(
    val data: ByteArray,
    val width: Int,
    val height: Int,
    /** Clockwise rotation that makes the frame upright (same meaning as `ImageInfo.rotationDegrees`). */
    val rotationDegrees: Int,
) {
    val uprightWidth: Int get() = if (rotationDegrees % 180 == 90) height else width
    val uprightHeight: Int get() = if (rotationDegrees % 180 == 90) width else height

    companion object {
        /** Copies a crop out of an already-extracted Y plane array (see [copyFrom] for the ImageProxy variant). */
        fun copyCrop(
            plane: ByteArray, rowStride: Int, left: Int, top: Int, width: Int, height: Int,
            rotationDegrees: Int, reuse: ByteArray? = null,
        ): LumaFrame {
            val out = reuse?.takeIf { it.size >= width * height } ?: ByteArray(width * height)
            for (row in 0 until height) System.arraycopy(plane, (top + row) * rowStride + left, out, row * width, width)
            return LumaFrame(out, width, height, rotationDegrees)
        }

        /** Copies the crop rectangle of the Y plane (one memcpy per row). */
        fun copyFrom(image: ImageProxy, reuse: ByteArray? = null): LumaFrame {
            val crop = image.cropRect
            val plane = image.planes[0]
            val w = crop.width()
            val h = crop.height()
            val out = reuse?.takeIf { it.size >= w * h } ?: ByteArray(w * h)
            val buf: ByteBuffer = plane.buffer
            val stride = plane.rowStride
            val pixelStride = plane.pixelStride
            check(pixelStride == 1) { "Y plane must have pixelStride 1" }
            for (row in 0 until h) {
                buf.position((crop.top + row) * stride + crop.left)
                buf.get(out, row * w, w)
            }
            return LumaFrame(out, w, h, image.imageInfo.rotationDegrees)
        }
    }
}

/**
 * Runs zxing-cpp on a [LumaFrame]. The preferred path hands the luma to the native reader as an 8-bit
 * bitmap (no colour conversion). Whether the native build accepts that format is verified at start-up by
 * [selfTest]; if not, [useRgbaFallback] switches to an RGBA copy (slower but known-good).
 */
class LumaDecoder(private val reader: BarcodeReader = BarcodeReader()) {
    @Volatile var useRgbaFallback = false
        private set

    private var bitmap: Bitmap? = null

    fun decode(frame: LumaFrame, options: BarcodeReader.Options): List<BarcodeReader.Result> {
        reader.options = options
        return if (useRgbaFallback) decodeRgba(frame) else {
            try {
                decodeLuma(frame)
            } catch (e: Throwable) {
                useRgbaFallback = true
                decodeRgba(frame)
            }
        }
    }

    private fun decodeLuma(frame: LumaFrame): List<BarcodeReader.Result> {
        val bmp = bitmapFor(frame.width, frame.height, Bitmap.Config.ALPHA_8)
        // ALPHA_8 rows may be padded: copy row by row into a buffer that matches rowBytes.
        val rowBytes = bmp.rowBytes
        val buf = if (rowBytes == frame.width) {
            ByteBuffer.wrap(frame.data, 0, frame.width * frame.height)
        } else {
            val padded = ByteArray(rowBytes * frame.height)
            for (r in 0 until frame.height) System.arraycopy(frame.data, r * frame.width, padded, r * rowBytes, frame.width)
            ByteBuffer.wrap(padded)
        }
        bmp.copyPixelsFromBuffer(buf)
        return reader.read(bmp, Rect(), frame.rotationDegrees)
    }

    private fun decodeRgba(frame: LumaFrame): List<BarcodeReader.Result> {
        val bmp = bitmapFor(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val px = IntArray(frame.width * frame.height)
        for (i in px.indices) {
            val y = frame.data[i].toInt() and 0xFF
            px[i] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
        }
        bmp.setPixels(px, 0, frame.width, 0, 0, frame.width, frame.height)
        return reader.read(bmp, Rect(), frame.rotationDegrees)
    }

    private fun bitmapFor(w: Int, h: Int, config: Bitmap.Config): Bitmap {
        val b = bitmap
        if (b != null && !b.isRecycled && b.width == w && b.height == h && b.config == config) return b
        b?.recycle()
        return Bitmap.createBitmap(w, h, config).also { bitmap = it }
    }

    /**
     * Decodes a built-in QR through the luma path; falls back to RGBA when that fails.
     * Call once on the decode thread before real frames. Returns true when the fast path works.
     */
    fun selfTest(): Boolean {
        val frame = SelfTestCode.frame()
        val options = BarcodeReader.Options(tryHarder = true, textMode = BarcodeReader.TextMode.PLAIN)
        val ok = runCatching { decode(frame, options).any { it.text == SelfTestCode.TEXT } }.getOrDefault(false)
        if (!ok) useRgbaFallback = true
        return ok && !useRgbaFallback
    }
}

/** A fixed 21x21 QR ("MIRA-SELFTEST"), upscaled to luma with a quiet zone. */
internal object SelfTestCode {
    const val TEXT = "MIRA-SELFTEST"
    private val ROWS = listOf(
        "111111100010101111111",
        "100000101011001000001",
        "101110100010101011101",
        "101110100101101011101",
        "101110101011101011101",
        "100000100111001000001",
        "111111101010101111111",
        "000000000100000000000",
        "101010100000100010010",
        "011001001011010001110",
        "001111111101000111101",
        "110110010101100101101",
        "010101101011001011110",
        "000000001110001101001",
        "111111100110100101000",
        "100000100000011110111",
        "101110101000101001111",
        "101110100001010000010",
        "101110101101001110101",
        "100000100111110100011",
        "111111101001001111101",
    )

    fun frame(scale: Int = 8, quiet: Int = 4): LumaFrame {
        val n = ROWS.size
        val size = (n + 2 * quiet) * scale
        val data = ByteArray(size * size) { 0xFF.toByte() }
        for (r in 0 until n) for (c in 0 until n) {
            if (ROWS[r][c] != '1') continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                data[((quiet + r) * scale + dy) * size + (quiet + c) * scale + dx] = 0
            }
        }
        return LumaFrame(data, size, size, 0)
    }
}
