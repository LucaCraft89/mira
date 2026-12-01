// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.lucacraft89.mira.core.qrgen.QrDecoder

/** zxing-core decoder for JVM tests (the app uses zxing-cpp). */
class JvmQrDecoder : QrDecoder {
    override fun decode(argb: IntArray, w: Int, h: Int): String? = try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, argb)))).text
    } catch (e: Exception) {
        null
    }
}
