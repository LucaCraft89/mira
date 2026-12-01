// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EcLevel
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.QrGradient
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import io.github.lucacraft89.mira.core.qrgen.ScanIssue
import io.github.lucacraft89.mira.core.qrgen.ScannabilityResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftBuilderTest {
    private fun draft(url: String = "https://example.com") = CreateDraft(form = CreateForm(url = url))
    private fun ready(d: CreateDraft) = DraftBuilder.build(d) as BuildOutcome.Ready

    @Test fun readyForValidForm() {
        val r = ready(draft("example.com"))
        assertEquals("https://example.com", r.text)
        assertEquals(CreateType.URL, r.type)
        assertEquals(EcLevel.M, r.matrix.ecLevel)
        assertEquals(4, r.matrix.quietZone)
        assertEquals(r.matrix.size.toDouble(), r.scene.canvasSize, 0.0)
    }

    @Test fun invalidForEmptyForm() {
        val o = DraftBuilder.build(CreateDraft())
        assertTrue(o is BuildOutcome.Invalid)
        assertEquals(FormErrorKind.REQUIRED, (o as BuildOutcome.Invalid).errors.single().kind)
    }

    @Test fun tooLong() {
        val o = DraftBuilder.build(CreateDraft(type = CreateType.TEXT, form = CreateForm(text = "x".repeat(10_000))))
        assertEquals(BuildOutcome.TooLong, o)
    }

    @Test fun ecAndQuietZoneAreApplied() {
        val r = ready(draft().copy(ec = EcLevel.Q, quietZone = 6))
        assertEquals(EcLevel.Q, r.matrix.ecLevel)
        assertEquals(6, r.matrix.quietZone)
    }

    @Test fun logoForcesH() {
        val d = draft().copy(ec = EcLevel.L, logo = LogoDraft(aspect = 1f, size = 0.2f))
        assertEquals(EcLevel.H, d.effectiveEc)
        val r = ready(d)
        assertEquals(EcLevel.H, r.matrix.ecLevel)
        assertNotNull(r.scene.logoBox)
        assertNotNull(r.style.logo)
    }

    @Test fun logoFractionsFollowAspect() {
        val wide = LogoDraft(aspect = 2f, size = 0.2f, padding = 0.03f).toQrLogo()
        assertEquals(0.2f, wide.widthFraction, 1e-6f)
        assertEquals(0.1f, wide.heightFraction, 1e-6f)
        assertEquals(0.03f, wide.paddingFraction, 1e-6f)
        val tall = LogoDraft(aspect = 0.5f, size = 0.2f).toQrLogo()
        assertEquals(0.1f, tall.widthFraction, 1e-6f)
        assertEquals(0.2f, tall.heightFraction, 1e-6f)
    }

    @Test fun logoValuesAreClamped() {
        val l = LogoDraft(aspect = 1f, size = 0.9f, padding = 0.9f).toQrLogo()
        assertEquals(LogoDraft.SIZE_MAX, l.widthFraction, 1e-6f)
        assertEquals(LogoDraft.PADDING_MAX, l.paddingFraction, 1e-6f)
        val m = LogoDraft(aspect = 1f, size = 0f, padding = -1f).toQrLogo()
        assertEquals(LogoDraft.SIZE_MIN, m.widthFraction, 1e-6f)
        assertEquals(0f, m.paddingFraction, 1e-6f)
    }

    @Test fun toStyleMapsEverything() {
        val d = draft().copy(
            foreground = 0xFF112233.toInt(), background = 0xFFEEEEEE.toInt(),
            gradientEnabled = true, gradientKind = GradientKind.RADIAL, gradientStart = 1, gradientEnd = 2, gradientAngle = 30f,
            dotShape = DotShape.CIRCLE, eyeFrameShape = EyeFrameShape.ROUNDED, eyeBallShape = EyeBallShape.DIAMOND, quietZone = 2,
        )
        val s = d.toStyle()
        assertEquals(0xFF112233.toInt(), s.foreground)
        assertEquals(QrGradient(GradientKind.RADIAL, 1, 2, 30f), s.gradient)
        assertEquals(DotShape.CIRCLE, s.dotShape)
        assertEquals(EyeFrameShape.ROUNDED, s.eyeFrameShape)
        assertEquals(EyeBallShape.DIAMOND, s.eyeBallShape)
        assertEquals(2, s.quietZoneModules)
        assertNull(s.logo)
        assertNull(draft().toStyle().gradient)
    }

    @Test fun withStyleRoundTripsAndKeepsLogoAndEc() {
        val style = QrStyle(
            foreground = 0xFF102030.toInt(), background = 0xFFF0F0F0.toInt(),
            gradient = QrGradient(GradientKind.LINEAR, 0xFF000000.toInt(), 0xFF3F51B5.toInt(), 90f),
            dotShape = DotShape.DIAMOND, eyeFrameShape = EyeFrameShape.CIRCLE, eyeBallShape = EyeBallShape.ROUNDED, quietZoneModules = 3,
        )
        val logo = LogoDraft(1f, 0.15f, 0.01f)
        val d = draft().copy(ec = EcLevel.Q, logo = logo).withStyle(style)
        assertEquals(style.copy(logo = d.toStyle().logo), d.toStyle())
        assertEquals(logo, d.logo)
        assertEquals(EcLevel.Q, d.ec)
        // applying a gradient-less preset switches the gradient off but keeps its parameters
        val off = d.withStyle(style.copy(gradient = null))
        assertFalse(off.gradientEnabled)
        assertEquals(d.gradientEnd, off.gradientEnd)
    }

    @Test fun sharedTextDrafts() {
        val url = CreateDraft.forSharedText("https://example.com/x")
        assertEquals(CreateType.URL, url.type)
        assertEquals("https://example.com/x", ready(url).text)
        val text = CreateDraft.forSharedText("  hello  world\nbye ")
        assertEquals(CreateType.TEXT, text.type)
        assertEquals("  hello  world\nbye ", ready(text).text)
        val styled = CreateDraft.forSharedText("hi", QrStyle(foreground = 0xFF123456.toInt()))
        assertEquals(0xFF123456.toInt(), styled.foreground)
    }

    // ---- guard ----

    @Test fun guardOkForDefaultStyle() {
        val state = GuardPolicy.run(ready(draft()), JvmQrDecoder())
        val result = (state as GuardUiState.Done).result
        assertTrue(result is ScannabilityResult.Ok)
        assertEquals(21.0, (result as ScannabilityResult.Ok).contrastRatio, 0.01)
    }

    @Test fun guardOkForShapedAndGradient() {
        val d = draft("https://example.com/path?q=1").copy(
            dotShape = DotShape.ROUNDED, eyeFrameShape = EyeFrameShape.ROUNDED, eyeBallShape = EyeBallShape.ROUNDED,
            gradientEnabled = true, gradientStart = 0xFF000000.toInt(), gradientEnd = 0xFF1A237E.toInt(),
        )
        val result = (GuardPolicy.run(ready(d), JvmQrDecoder()) as GuardUiState.Done).result
        assertTrue(result.toString(), result is ScannabilityResult.Ok)
    }

    @Test fun guardWarnsOnLowContrast() {
        val d = draft().copy(foreground = 0xFFCCCCCC.toInt())
        val result = (GuardPolicy.run(ready(d), JvmQrDecoder()) as GuardUiState.Done).result
        assertTrue(result is ScannabilityResult.WontScanReliably)
        assertTrue(ScanIssue.LOW_CONTRAST in (result as ScannabilityResult.WontScanReliably).issues)
        assertTrue(result.contrastRatio < 3.0)
    }

    @Test fun guardWarnsOnTinyQuietZone() {
        val result = (GuardPolicy.run(ready(draft().copy(quietZone = 0)), JvmQrDecoder()) as GuardUiState.Done).result
        assertTrue((result as ScannabilityResult.WontScanReliably).issues.contains(ScanIssue.SMALL_QUIET_ZONE))
    }

    @Test fun guardWarnsOnHugeLogo() {
        val d = draft().copy(logo = LogoDraft(1f, LogoDraft.SIZE_MAX, LogoDraft.PADDING_MAX))
        val result = (GuardPolicy.run(ready(d), JvmQrDecoder()) as GuardUiState.Done).result
        assertTrue(result.toString(), result is ScannabilityResult.WontScanReliably)
        assertTrue(ScanIssue.LOGO_TOO_LARGE in (result as ScannabilityResult.WontScanReliably).issues)
    }

    @Test fun guardSurvivesDecoderCrash() {
        val crashing = object : io.github.lucacraft89.mira.core.qrgen.QrDecoder {
            override fun decode(argb: IntArray, w: Int, h: Int): String? = error("boom")
        }
        // The core guard turns a throwing decoder into DECODE_FAILED instead of throwing.
        val result = (GuardPolicy.run(ready(draft()), crashing) as GuardUiState.Done).result
        assertTrue(ScanIssue.DECODE_FAILED in (result as ScannabilityResult.WontScanReliably).issues)
    }

    @Test fun guardPolicy() {
        assertEquals(GuardUiState.Checking, GuardPolicy.immediateState(ready(draft())))
        assertEquals(GuardUiState.Idle, GuardPolicy.immediateState(BuildOutcome.TooLong))
        assertEquals(GuardUiState.Idle, GuardPolicy.immediateState(BuildOutcome.Invalid(emptyList())))
        assertTrue(GuardPolicy.shouldCheck(ready(draft())))
        assertFalse(GuardPolicy.shouldCheck(BuildOutcome.TooLong))
        assertTrue(GuardPolicy.DEBOUNCE_MS in 150L..1000L)
    }
}
