// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannabilityGuardTest {
    private val text = "https://example.com/guard"

    private fun issues(r: ScannabilityResult) = (r as ScannabilityResult.WontScanReliably).issues

    @Test fun contrastMath() {
        assertEquals(21.0, ScannabilityGuard.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 1e-9)
        assertEquals(1.0, ScannabilityGuard.contrastRatio(0xFF123456.toInt(), 0xFF123456.toInt()), 1e-9)
        assertEquals(4.54, ScannabilityGuard.contrastRatio(0xFF767676.toInt(), 0xFFFFFFFF.toInt()), 0.02)
    }

    @Test fun goodStyleIsOk() {
        val m = QrEncoder.encode(text, EcLevel.M, 4)
        val r = ScannabilityGuard.check(m, QrStyle(dotShape = DotShape.ROUNDED), JvmQrDecoder)
        assertTrue(r.toString(), r is ScannabilityResult.Ok)
    }

    @Test fun lowContrast() {
        val m = QrEncoder.encode(text, EcLevel.M, 4)
        val r = ScannabilityGuard.check(m, QrStyle(foreground = 0xFFBBBBBB.toInt()), JvmQrDecoder)
        assertTrue(ScanIssue.LOW_CONTRAST in issues(r))
    }

    @Test fun invertedPolarity() {
        val m = QrEncoder.encode(text, EcLevel.M, 4)
        val st = QrStyle(foreground = 0xFFFFFFFF.toInt(), background = 0xFF000000.toInt())
        val r = ScannabilityGuard.check(m, st, JvmQrDecoder)
        assertTrue(ScanIssue.INVERTED in issues(r))
        assertTrue(ScanIssue.DECODE_FAILED in issues(r)) // the JVM test decoder does not try inverted
    }

    @Test fun smallLogoOk() {
        val logo = QrLogo("l", 0.15f, 0.15f, 0.02f)
        val m = QrEncoder.encode(text, EcLevel.L, 4, logo)
        val r = ScannabilityGuard.check(m, QrStyle(logo = logo), JvmQrDecoder)
        assertTrue(r.toString(), r is ScannabilityResult.Ok)
    }

    @Test fun oversizedLogo() {
        val logo = QrLogo("l", 0.6f, 0.6f, 0.05f)
        val m = QrEncoder.encode(text, EcLevel.H, 4, logo)
        val r = ScannabilityGuard.check(m, QrStyle(logo = logo), JvmQrDecoder)
        assertTrue(ScanIssue.LOGO_TOO_LARGE in issues(r))
        assertTrue(ScanIssue.DECODE_FAILED in issues(r))
    }

    @Test fun logoWithoutHighEcAndSmallQuietZone() {
        val logo = QrLogo("l", 0.1f, 0.1f, 0.01f)
        val m = QrEncoder.encode(text, EcLevel.M, 0) // encoded without the logo
        val r = ScannabilityGuard.check(m, QrStyle(logo = logo, quietZoneModules = 0), JvmQrDecoder)
        assertTrue(ScanIssue.LOGO_EC_TOO_LOW in issues(r))
        assertTrue(ScanIssue.SMALL_QUIET_ZONE in issues(r))
    }

    @Test fun gradientWorstStopDecidesContrast() {
        val m = QrEncoder.encode(text, EcLevel.M, 4)
        val st = QrStyle(gradient = QrGradient(GradientKind.LINEAR, 0xFF000000.toInt(), 0xFFDDDDDD.toInt()))
        assertTrue(ScanIssue.LOW_CONTRAST in issues(ScannabilityGuard.check(m, st, JvmQrDecoder)))
    }
}
