// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

class RenderTest {
    private fun xml(s: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(s.byteInputStream()).documentElement

    private fun Element.all(tag: String) = getElementsByTagName(tag)

    @Test fun svgIsValidXmlWithSinglePath() {
        val m = QrEncoder.encode("https://example.com", EcLevel.M, 4)
        val root = xml(SvgWriter.write(m, QrStyle()))
        assertEquals("svg", root.localName)
        assertEquals("0 0 ${m.size} ${m.size}", root.getAttribute("viewBox"))
        assertEquals(1, root.all("path").length)
        assertEquals("evenodd", (root.all("path").item(0) as Element).getAttribute("fill-rule"))
        assertEquals(1, root.all("rect").length)
    }

    @Test fun svgGradientsAndShapes() {
        val m = QrEncoder.encode("gradient", EcLevel.Q, 4)
        for (kind in GradientKind.values()) {
            val style = QrStyle(
                gradient = QrGradient(kind, 0xFF0000AA.toInt(), 0x80AA0000.toInt(), 30f),
                dotShape = DotShape.CIRCLE, eyeFrameShape = EyeFrameShape.ROUNDED, eyeBallShape = EyeBallShape.DIAMOND,
            )
            val root = xml(SvgWriter.write(m, style))
            val tag = if (kind == GradientKind.LINEAR) "linearGradient" else "radialGradient"
            assertEquals(1, root.all(tag).length)
            assertEquals(2, root.all("stop").length)
            assertEquals("url(#g)", (root.all("path").item(0) as Element).getAttribute("fill"))
            assertTrue((root.all("stop").item(1) as Element).hasAttribute("stop-opacity"))
        }
    }

    @Test fun svgLogoPlaceholderAndHref() {
        val logo = QrLogo("h", 0.2f, 0.2f, 0.02f)
        val m = QrEncoder.encode("logo", EcLevel.L, 4, logo)
        val style = QrStyle(logo = logo)
        val ph = xml(SvgWriter.write(m, style))
        assertEquals(2, ph.all("rect").length) // background + logo placeholder
        val img = xml(SvgWriter.write(m, style, "data:image/png;base64,AAA=&x"))
        assertEquals(1, img.all("image").length)
        assertTrue((img.all("image").item(0) as Element).getAttribute("href").endsWith("&x"))
        assertTrue(SvgWriter.write(m, style).length < SvgWriter.write(m, QrStyle()).length)
    }

    @Test fun svgIsCompact() {
        val m = QrEncoder.encode("https://example.com/some/path", EcLevel.M, 4)
        assertTrue(SvgWriter.write(m, QrStyle()).length < 6000)
    }

    @Test fun rasterizerBasics() {
        val m = QrEncoder.encode("raster", EcLevel.M, 4)
        val n = m.size * 4
        val px = Rasterizer.render(m, QrStyle(foreground = 0xFF102030.toInt(), background = 0xFFEEEEEE.toInt()), n)
        assertEquals(n * n, px.size)
        assertEquals(0xFFEEEEEE.toInt(), px[0])
        val q = m.quietZone * 4
        assertEquals(0xFF102030.toInt(), px[(q + 2) * n + q + 2])
    }

    @Test fun allShapesDecode() {
        val m = QrEncoder.encode("https://example.com/shapes", EcLevel.Q, 4)
        for (dot in DotShape.values()) for (frame in EyeFrameShape.values()) for (ball in EyeBallShape.values()) {
            val st = QrStyle(dotShape = dot, eyeFrameShape = frame, eyeBallShape = ball)
            val s = m.size * 10
            assertEquals("$dot/$frame/$ball", m.text, JvmQrDecoder.decode(Rasterizer.render(m, st, s), s, s))
        }
    }

    @Test fun gradientDecodes() {
        val m = QrEncoder.encode("gradient scan", EcLevel.M, 4)
        val st = QrStyle(
            gradient = QrGradient(GradientKind.LINEAR, 0xFF000066.toInt(), 0xFF660000.toInt(), 45f),
            dotShape = DotShape.ROUNDED,
        )
        val s = m.size * 10
        assertEquals(m.text, JvmQrDecoder.decode(Rasterizer.render(m, st, s), s, s))
    }
}
