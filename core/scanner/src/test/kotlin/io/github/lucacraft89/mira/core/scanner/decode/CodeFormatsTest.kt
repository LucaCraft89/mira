// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeFormatsTest {
    @Test fun twoDFormatsAreNotLinear() {
        for (f in listOf("QRCode", "MicroQRCode", "DataMatrix", "Aztec", "PDF417")) assertFalse(f, CodeFormats.isLinear(f))
    }

    @Test fun barcodesAreLinear() {
        for (f in listOf("EAN13", "EAN8", "UPCA", "Code128", "Code39", "ITF", "Codabar")) assertTrue(f, CodeFormats.isLinear(f))
    }
}
