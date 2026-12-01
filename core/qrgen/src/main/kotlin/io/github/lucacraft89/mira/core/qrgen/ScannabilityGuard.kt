// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Platform decoder abstraction (zxing-cpp on Android, zxing core in JVM tests). */
interface QrDecoder {
    /** [argb] is opaque row-major ARGB. Returns the decoded text or null. */
    fun decode(argb: IntArray, w: Int, h: Int): String?
}

enum class ScanIssue {
    LOW_CONTRAST, INVERTED, LOGO_TOO_LARGE, LOGO_OVER_FINDER, LOGO_EC_TOO_LOW, SMALL_QUIET_ZONE,
    DECODE_FAILED, DECODE_MISMATCH,
}

sealed interface ScannabilityResult {
    data class Ok(val contrastRatio: Double) : ScannabilityResult
    data class WontScanReliably(
        val reason: String,
        val issues: List<ScanIssue>,
        val contrastRatio: Double,
    ) : ScannabilityResult
}

object ScannabilityGuard {
    const val MIN_CONTRAST = 3.0
    const val MIN_QUIET_ZONE = 2

    /** WCAG 2.x relative luminance of the sRGB colour (alpha ignored). */
    fun relativeLuminance(argb: Int): Double {
        fun lin(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin((argb shr 16) and 0xFF) + 0.7152 * lin((argb shr 8) and 0xFF) + 0.0722 * lin(argb and 0xFF)
    }

    /** WCAG contrast ratio in 1..21 between two colours (alpha composited over [over]). */
    fun contrastRatio(a: Int, b: Int, over: Int = 0xFFFFFFFF.toInt()): Double {
        val la = relativeLuminance(composite(a, over))
        val lb = relativeLuminance(composite(b, over))
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Composites [src] over [dst] (dst treated as opaque if its alpha is 255). */
    fun composite(src: Int, dst: Int): Int {
        val a = (src ushr 24) and 0xFF
        if (a == 255) return src or (0xFF shl 24)
        val k = a / 255.0
        fun ch(s: Int) = Math.round(((src shr s) and 0xFF) * k + ((dst shr s) and 0xFF) * (1 - k)).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /**
     * Static checks (contrast, polarity, logo size/placement, quiet zone) plus a real decode
     * of a software rendering. For gradients the worst foreground stop decides.
     */
    fun check(
        matrix: QrMatrix,
        style: QrStyle,
        decoder: QrDecoder,
        renderScale: Int = 8,
    ): ScannabilityResult {
        val issues = ArrayList<ScanIssue>()
        val reasons = ArrayList<String>()

        val bg = composite(style.background, 0xFFFFFFFF.toInt())
        val fgStops = (style.gradient?.let { listOf(it.startColor, it.endColor) } ?: listOf(style.foreground))
            .map { composite(it, bg) }
        val ratio = fgStops.minOf { contrastRatio(it, bg) }
        val bgL = relativeLuminance(bg)
        val inverted = fgStops.map { relativeLuminance(it) }.average() > bgL

        if (inverted) {
            issues += ScanIssue.INVERTED
            reasons += "Light modules on a dark background (inverted); many scanners cannot read this"
        }
        if (ratio < MIN_CONTRAST) {
            issues += ScanIssue.LOW_CONTRAST
            reasons += "Contrast ratio %.1f:1 is below %.0f:1".format(java.util.Locale.ROOT, ratio, MIN_CONTRAST)
        }
        if (matrix.quietZone < MIN_QUIET_ZONE) {
            issues += ScanIssue.SMALL_QUIET_ZONE
            reasons += "Quiet zone of ${matrix.quietZone} modules is too small"
        }
        style.logo?.let { logo ->
            if (matrix.ecLevel != EcLevel.H) {
                issues += ScanIssue.LOGO_EC_TOO_LOW
                reasons += "A logo needs error correction level H"
            }
            val covered = QrGeometry.coveredModuleCount(matrix, logo).toDouble() / (matrix.moduleCount.toDouble() * matrix.moduleCount)
            val safe = QrEncoder.safeLogoAreaFraction(matrix.ecLevel)
            if (covered > safe) {
                issues += ScanIssue.LOGO_TOO_LARGE
                reasons += "Logo covers %.0f%% of the code (safe limit %.0f%%)".format(java.util.Locale.ROOT, covered * 100, safe * 100)
            }
            if (QrGeometry.logoOverlapsFinder(matrix, logo)) {
                issues += ScanIssue.LOGO_OVER_FINDER
                reasons += "Logo overlaps a corner eye"
            }
        }

        val px = matrix.size * renderScale
        val argb = Rasterizer.render(matrix, style, px)
        val flat = IntArray(argb.size) { composite(argb[it], 0xFFFFFFFF.toInt()) }
        val decoded = try { decoder.decode(flat, px, px) } catch (e: Exception) { null }
        if (decoded == null) {
            issues += ScanIssue.DECODE_FAILED
            reasons += "A test scan of the rendered code failed"
        } else if (decoded != matrix.text) {
            issues += ScanIssue.DECODE_MISMATCH
            reasons += "A test scan returned different content"
        }

        return if (issues.isEmpty()) ScannabilityResult.Ok(ratio)
        else ScannabilityResult.WontScanReliably(reasons.joinToString("; "), issues, ratio)
    }
}
