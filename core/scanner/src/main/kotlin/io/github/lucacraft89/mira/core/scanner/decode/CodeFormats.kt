// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

/** Format facts the scanner needs beyond what zxing-cpp reports. */
object CodeFormats {
    private val TWO_D = setOf("QRCode", "MicroQRCode", "RMQRCode", "DataMatrix", "Aztec", "PDF417", "MaxiCode")

    /**
     * 1D (linear) barcode, by zxing-cpp format name. Their reported position is the scan line that happened to read
     * them, which moves along the bars from one decode to the next: not a tracking error.
     */
    fun isLinear(format: String): Boolean = format !in TWO_D
}
