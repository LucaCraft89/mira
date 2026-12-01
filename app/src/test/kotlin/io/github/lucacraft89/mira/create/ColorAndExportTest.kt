// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class ColorAndExportTest {

    @Test fun hexFormatAndParse() {
        assertEquals("#3F51B5", ColorMath.toHex(0xFF3F51B5.toInt()))
        assertEquals("#00000A", ColorMath.toHex(0xFF00000A.toInt()))
        assertEquals(0xFF3F51B5.toInt(), ColorMath.parseHex("#3f51b5"))
        assertEquals(0xFF3F51B5.toInt(), ColorMath.parseHex("3F51B5"))
        assertEquals(0xFFAABBCC.toInt(), ColorMath.parseHex("#abc"))
        assertEquals(0x80112233.toInt(), ColorMath.parseHex("80112233"))
        assertNull(ColorMath.parseHex(""))
        assertNull(ColorMath.parseHex("#12"))
        assertNull(ColorMath.parseHex("#GGGGGG"))
        assertNull(ColorMath.parseHex("#1234567"))
    }

    @Test fun hsvKnownColours() {
        assertEquals(0xFFFF0000.toInt(), ColorMath.fromHsv(0f, 1f, 1f))
        assertEquals(0xFF00FF00.toInt(), ColorMath.fromHsv(120f, 1f, 1f))
        assertEquals(0xFF0000FF.toInt(), ColorMath.fromHsv(240f, 1f, 1f))
        assertEquals(0xFFFFFFFF.toInt(), ColorMath.fromHsv(0f, 0f, 1f))
        assertEquals(0xFF000000.toInt(), ColorMath.fromHsv(200f, 0.5f, 0f))
        assertEquals(0xFFFF0000.toInt(), ColorMath.fromHsv(360f, 1f, 1f))
        assertEquals(0xFF00FFFF.toInt(), ColorMath.fromHsv(180f, 1f, 1f))
        val g = ColorMath.toHsv(0xFF00FF00.toInt())
        assertEquals(120f, g.h, 0.01f)
        assertEquals(1f, g.s, 1e-4f)
        assertEquals(0f, ColorMath.toHsv(0xFF808080.toInt()).s, 1e-4f)
    }

    @Test fun hsvRoundTripWithinOneStep() {
        var seed = 12345
        repeat(200) {
            seed = seed * 1103515245 + 12345
            val c = 0xFF000000.toInt() or (seed ushr 8 and 0xFFFFFF)
            val hsv = ColorMath.toHsv(c)
            val back = ColorMath.fromHsv(hsv.h, hsv.s, hsv.v)
            for (shift in intArrayOf(16, 8, 0)) {
                val d = ((c shr shift) and 0xFF) - ((back shr shift) and 0xFF)
                assertTrue("channel off by $d for #${Integer.toHexString(c)}", kotlin.math.abs(d) <= 1)
            }
        }
    }

    @Test fun opaque() {
        assertEquals(0xFF112233.toInt(), ColorMath.opaque(0x00112233))
    }

    // ---- file naming ----

    private val t0 = 1_800_000_000_000L // 2027-01-15T08:00:00Z

    @Test fun fileNameHasTypeSlugAndStamp() {
        val n = ExportNaming.fileName(CreateType.URL, "https://www.Example.com/a/b?c=1", ExportFormat.PNG, t0, ZoneOffset.UTC)
        assertEquals("mira-qr-url-example-com-a-b-c-1-20270115-080000.png", n)
    }

    @Test fun fileNameRespectsZoneAndFormat() {
        val n = ExportNaming.fileName(CreateType.WIFI, "Home Net", ExportFormat.SVG, t0, ZoneId.of("Asia/Tokyo"))
        assertEquals("mira-qr-wifi-home-net-20270115-170000.svg", n)
    }

    @Test fun fileNameWithoutHint() {
        assertEquals(
            "mira-qr-text-20270115-080000.png",
            ExportNaming.fileName(CreateType.TEXT, "  \n ", ExportFormat.PNG, t0, ZoneOffset.UTC),
        )
        assertEquals(
            "mira-qr-sms-20270115-080000.png",
            ExportNaming.fileName(CreateType.SMS, "+++", ExportFormat.PNG, t0, ZoneOffset.UTC),
        )
    }

    @Test fun slugIsBoundedAsciiAndSafe() {
        val s = ExportNaming.slug("../../etc/passwd\u0000 éè CAFFÈ ".repeat(5))
        assertTrue(s.length <= ExportNaming.MAX_SLUG)
        assertTrue(s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' })
        assertTrue(!s.startsWith("-") && !s.endsWith("-"))
        assertEquals("", ExportNaming.slug("éè"))
        assertEquals("hello-world", ExportNaming.slug("Hello, World!"))
        assertEquals("mailto-a-b-com".removePrefix("mailto-"), ExportNaming.slug("mailto:a@b.com"))
    }

    @Test fun resolutionsAndMime() {
        assertEquals(listOf(512, 1024, 2048, 4096), ExportResolution.entries.map { it.px })
        assertEquals(1024, ExportResolution.Default.px)
        assertEquals("image/png", ExportFormat.PNG.mimeType)
        assertEquals("image/svg+xml", ExportFormat.SVG.mimeType)
    }
}
