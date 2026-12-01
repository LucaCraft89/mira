// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.graphics.Bitmap
import io.github.lucacraft89.mira.core.qrgen.QrDecoder
import zxingcpp.BarcodeReader

/**
 * [QrDecoder] backed by zxing-cpp, the same engine the scanner uses, so the scannability
 * guard answers "will Mira's own scanner read this".
 *
 * Needs `implementation(libs.zxing.cpp.android)` in app/build.gradle.kts.
 */
class ZxingCppQrDecoder : QrDecoder {
    override fun decode(argb: IntArray, w: Int, h: Int): String? {
        val bitmap = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
        try {
            val reader = BarcodeReader(
                BarcodeReader.Options(
                    formats = setOf(BarcodeReader.Format.QR_CODE),
                    tryHarder = true,
                    tryRotate = false,
                    tryInvert = false,
                    tryDownscale = true,
                    textMode = BarcodeReader.TextMode.PLAIN,
                ),
            )
            return reader.read(bitmap)
                .firstOrNull { r ->
                    val e = r.error
                    (e == null || e.type == BarcodeReader.ErrorType.NONE) && !r.text.isNullOrEmpty()
                }
                ?.text
        } finally {
            bitmap.recycle()
        }
    }
}
