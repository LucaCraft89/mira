// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** JVM test decoder backed by zxing core; no AWT needed. */
object JvmQrDecoder : QrDecoder {
    override fun decode(argb: IntArray, w: Int, h: Int): String? = try {
        val reader = MultiFormatReader()
        reader.setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            ),
        )
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, argb)))).text
    } catch (e: com.google.zxing.ReaderException) {
        null
    }
}
