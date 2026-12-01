// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import kotlin.math.sqrt

object QrEncoder {

    /**
     * Encodes [text]. When [logo] is non-null the EC level is raised to H.
     * @throws IllegalArgumentException if text is empty or too long for a QR code.
     */
    fun encode(
        text: String,
        ecLevel: EcLevel = EcLevel.M,
        quietZoneModules: Int = 4,
        logo: QrLogo? = null,
    ): QrMatrix {
        require(text.isNotEmpty()) { "text must not be empty" }
        require(quietZoneModules >= 0) { "quietZoneModules must be >= 0" }
        val effective = if (logo != null) EcLevel.H else ecLevel
        val code = try {
            Encoder.encode(text, effective.toZx(), mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        } catch (e: WriterException) {
            throw IllegalArgumentException("text too long for a QR code", e)
        }
        val m = code.matrix
        val n = m.width
        val bits = BooleanArray(n * n)
        for (y in 0 until n) for (x in 0 until n) bits[y * n + x] = m.get(x, y).toInt() == 1
        return QrMatrix(text, effective, n, quietZoneModules, bits)
    }

    /**
     * Conservative share of the symbol area a centre logo may cover (including its padding).
     * H restores up to ~30% of codewords; we use well under that because covered area is not
     * spread evenly over codewords.
     */
    fun safeLogoAreaFraction(ec: EcLevel): Double = when (ec) {
        EcLevel.L -> 0.0
        EcLevel.M -> 0.04
        EcLevel.Q -> 0.08
        EcLevel.H -> 0.18
    }

    /** Side length fraction of a square centre area for [ec]. */
    fun safeLogoSideFraction(ec: EcLevel): Double = sqrt(safeLogoAreaFraction(ec))

    private fun EcLevel.toZx() = when (this) {
        EcLevel.L -> ErrorCorrectionLevel.L
        EcLevel.M -> ErrorCorrectionLevel.M
        EcLevel.Q -> ErrorCorrectionLevel.Q
        EcLevel.H -> ErrorCorrectionLevel.H
    }
}
