// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class QrEncoderAndStyleTest {
    @Test fun encodesFinderPatterns() {
        val m = QrEncoder.encode("hello", EcLevel.M, 4)
        assertEquals(21, m.moduleCount)
        assertEquals(29, m.size)
        assertEquals(4, m.quietZone)
        assertEquals(3, m.finderRegions.size)
        for (f in m.finderRegions) {
            assertTrue(m.isDark(f.x, f.y))
            assertTrue(f.isFrame(f.x, f.y))
            assertTrue(f.isBall(f.x + 3, f.y + 3))
            assertTrue(m.isDark(f.x + 3, f.y + 3))
            assertFalse(m.isDark(f.x + 1, f.y + 1))
            assertFalse(f.isFrame(f.x + 1, f.y + 1))
        }
        assertTrue(m.isFinderModule(20, 0))
        assertFalse(m.isFinderModule(10, 10))
        assertFalse(m.isDark(-1, 0))
    }

    @Test fun logoRaisesEcToH() {
        val logo = QrLogo("l", 0.2f, 0.2f)
        assertEquals(EcLevel.H, QrEncoder.encode("x", EcLevel.L, 4, logo).ecLevel)
        assertEquals(EcLevel.L, QrEncoder.encode("x", EcLevel.L, 4).ecLevel)
        assertTrue(QrEncoder.safeLogoAreaFraction(EcLevel.H) > QrEncoder.safeLogoAreaFraction(EcLevel.M))
        assertEquals(0.0, QrEncoder.safeLogoAreaFraction(EcLevel.L), 0.0)
    }

    @Test fun rejectsBadInput() {
        try { QrEncoder.encode(""); fail() } catch (_: IllegalArgumentException) {}
        try { QrEncoder.encode("x".repeat(8000)); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun styleJsonRoundTrip() {
        val s = QrStyle(
            foreground = 0xFF112233.toInt(), background = 0x80FFFFFF.toInt(),
            gradient = QrGradient(GradientKind.RADIAL, 0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 45f),
            dotShape = DotShape.DIAMOND, eyeFrameShape = EyeFrameShape.CIRCLE, eyeBallShape = EyeBallShape.ROUNDED,
            logo = QrLogo("content://x/\"y\"\\z", 0.18f, 0.2f, 0.03f), quietZoneModules = 2,
        )
        val j = s.toJson()
        assertEquals(s, QrStyle.fromJson(j))
        assertEquals(j, QrStyle.fromJson(j).toJson())
        val d = QrStyle()
        assertEquals(d, QrStyle.fromJson(d.toJson()))
        assertNull(QrStyle.fromJson(d.toJson()).gradient)
    }

    @Test fun styleJsonToleratesUnknownEnums() {
        val s = QrStyle.fromJson("""{"v":2,"dot":"HEXAGON","fg":"#FF000000","extra":[1,2,{"a":null}]}""")
        assertEquals(DotShape.SQUARE, s.dotShape)
    }
}
