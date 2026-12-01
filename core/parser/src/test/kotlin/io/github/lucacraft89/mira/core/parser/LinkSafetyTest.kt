// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import io.github.lucacraft89.mira.core.parser.LinkWarning.BLOCKED_SCHEME
import io.github.lucacraft89.mira.core.parser.LinkWarning.INSECURE_HTTP
import io.github.lucacraft89.mira.core.parser.LinkWarning.NON_WEB_SCHEME
import io.github.lucacraft89.mira.core.parser.LinkWarning.PUNYCODE_OR_LOOKALIKE
import io.github.lucacraft89.mira.core.parser.LinkWarning.RAW_IP_HOST
import io.github.lucacraft89.mira.core.parser.LinkWarning.URL_SHORTENER
import io.github.lucacraft89.mira.core.parser.LinkWarning.USERINFO_TRICK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkSafetyTest {
    private val jvm = JvmSpoofDetector
    private fun a(u: String) = LinkSafety.analyze(u, jvm)

    @Test fun cleanHttps() {
        val r = a("https://www.example.com/path?q=1#x")
        assertEquals("example.com", r.registrableDomain)
        assertEquals("www.example.com", r.host)
        assertEquals("https", r.scheme)
        assertEquals("https://www.example.com/path?q=1#x", r.url)
        assertTrue(r.warnings.isEmpty())
        assertFalse(r.hasWarnings)
        assertFalse(r.isBlocked)
    }

    @Test fun registrableDomainUsesPsl() {
        assertEquals("example.co.uk", a("https://shop.example.co.uk/").registrableDomain)
        assertEquals("example.com.au", a("https://a.b.example.com.au").registrableDomain)
        assertEquals("example.co.jp", a("https://www.example.co.jp").registrableDomain)
        assertEquals("example.com.br", a("https://example.com.br").registrableDomain)
        assertEquals("evil.github.io", a("https://evil.github.io/login").registrableDomain)
        assertEquals("example.org", a("https://EXAMPLE.org:8443/x").registrableDomain)
        assertEquals("example.com", a("https://example.com.:443/").registrableDomain)
    }

    @Test fun pslHostThatIsASuffix() {
        assertEquals("co.uk", a("https://co.uk").registrableDomain)
        assertEquals("localhost", a("http://localhost:8080/").registrableDomain)
    }

    @Test fun http() {
        assertEquals(setOf(INSECURE_HTTP), a("http://example.com").warnings)
        assertEquals(setOf(INSECURE_HTTP), a("HTTP://EXAMPLE.COM/").warnings)
    }

    @Test fun userinfoTrick() {
        val r = a("https://google.com@evil.example/login")
        assertEquals("evil.example", r.host)
        assertEquals("evil.example", r.registrableDomain)
        assertEquals(setOf(USERINFO_TRICK), r.warnings)
        assertTrue(USERINFO_TRICK in a("https://user:pw@example.com").warnings)
        assertTrue(USERINFO_TRICK in a("https://accounts.google.com%2F@evil.example").warnings)
        // backslash ends the authority in browsers: host is evil.example, '@' is in the path
        val b = a("https://evil.example\\@google.com/")
        assertEquals("evil.example", b.registrableDomain)
        assertFalse(USERINFO_TRICK in b.warnings)
        // '@' in path/query is not userinfo
        assertTrue(a("https://example.com/a@b?x=y@z").warnings.isEmpty())
    }

    @Test fun rawIpv4() {
        for (u in listOf(
            "http://192.168.1.10/admin", "https://8.8.8.8", "http://127.0.0.1:3000", "http://2130706433/", "http://0x7f000001/",
            "http://017700000001/", "http://0x7f.0.0.1/", "http://127.1/", "http://0300.0250.0.1", "http://3232235777",
        )) {
            assertTrue("$u: ${a(u).warnings}", RAW_IP_HOST in a(u).warnings)
        }
        assertEquals("127.0.0.1", a("http://2130706433/").registrableDomain)
        assertEquals("127.0.0.1", a("http://0x7f000001/").registrableDomain)
        assertEquals("127.0.0.1", a("http://017700000001/").registrableDomain)
        assertEquals("127.0.0.1", a("http://127.1/").registrableDomain)
        assertEquals("192.168.0.1", a("http://0300.0250.0.1").registrableDomain)
        assertEquals(setOf(INSECURE_HTTP, RAW_IP_HOST), a("http://2130706433/").warnings)
        assertEquals(setOf(RAW_IP_HOST), a("https://1.2.3.4/").warnings)
    }

    @Test fun nonIpNumericLookingHosts() {
        assertFalse(RAW_IP_HOST in a("https://123.com").warnings)
        assertFalse(RAW_IP_HOST in a("https://1.2.3.4.example.com").warnings)
        assertFalse(RAW_IP_HOST in a("https://0x.example").warnings)
        // invalid numeric forms still flagged (browsers would reject or reinterpret)
        assertTrue(RAW_IP_HOST in a("https://999.999.999.999").warnings)
    }

    @Test fun rawIpv6() {
        assertTrue(RAW_IP_HOST in a("http://[::1]:8080/").warnings)
        assertTrue(RAW_IP_HOST in a("https://[2001:db8::7]/x").warnings)
        assertTrue(RAW_IP_HOST in a("https://[::ffff:192.0.2.128]").warnings)
        assertEquals("2001:db8::7", a("https://[2001:DB8::7]/").registrableDomain)
        assertEquals("[2001:db8::7]", a("https://[2001:db8::7]:99/").host)
        // truncated bracket must not throw
        assertTrue(RAW_IP_HOST in a("https://[::1").warnings)
    }

    @Test fun shorteners() {
        for (h in listOf(
            "bit.ly", "t.co", "tinyurl.com", "goo.gl", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly", "shorturl.at",
            "tiny.cc", "lnkd.in", "t.ly", "rb.gy", "s.id", "qr.link",
        )) {
            val r = a("https://$h/AbC123")
            assertTrue("$h ${r.warnings}", URL_SHORTENER in r.warnings)
            assertEquals(h, r.registrableDomain)
        }
        assertTrue(URL_SHORTENER in a("https://www.bit.ly/x").warnings)
        assertTrue(URL_SHORTENER in a("https://BIT.LY/x").warnings)
        assertFalse(URL_SHORTENER in a("https://notbit.ly.example.com/").warnings)
        assertFalse(URL_SHORTENER in a("https://bit.ly.example.com/").warnings)
        assertFalse(URL_SHORTENER in a("https://example.com/bit.ly").warnings)
    }

    @Test fun punycode() {
        val r = a("https://xn--pple-43d.com/")
        assertTrue(PUNYCODE_OR_LOOKALIKE in r.warnings)
        assertEquals("xn--pple-43d.com", r.registrableDomain)
        assertTrue(PUNYCODE_OR_LOOKALIKE in a("https://sub.xn--80ak6aa92e.com").warnings)
        assertTrue(PUNYCODE_OR_LOOKALIKE in LinkSafety.analyze("https://xn--pple-43d.com").warnings) // no spoof detector needed
    }

    @Test fun unicodeHostsAreConvertedAndFlagged() {
        val r = a("https://münchen.de/")
        assertTrue(PUNYCODE_OR_LOOKALIKE in r.warnings)
        assertEquals("xn--mnchen-3ya.de", r.registrableDomain)
        assertEquals("xn--mnchen-3ya.de", r.host)
        // Cyrillic 'а' (U+0430) inside "apple"
        val cyr = a("https://аpple.com")
        assertTrue(PUNYCODE_OR_LOOKALIKE in cyr.warnings)
        assertTrue(cyr.registrableDomain!!.startsWith("xn--"))
        // fullwidth ideographic full stop acts as a dot
        assertEquals("example.com", a("https://www。example。com").registrableDomain)
    }

    @Test fun mixedScriptDetectionOnJvm() {
        assertTrue(jvm.isSuspicious("pаypal.com")) // Latin + Cyrillic
        assertTrue(jvm.isSuspicious("gοogle.com")) // Latin + Greek omicron
        assertTrue(jvm.isSuspicious("аο.com")) // Cyrillic + Greek
        assertFalse(jvm.isSuspicious("example.com"))
        assertFalse(jvm.isSuspicious("münchen.de"))
        assertFalse(jvm.isSuspicious("пример.рф")) // single-script Cyrillic
        assertFalse(jvm.isSuspicious("例え.jp"))
        assertFalse(jvm.isSuspicious("ex-ample123.com"))
        assertTrue(jvm.isSuspicious("exa​mple.com")) // zero-width space
        // scripts only need to be consistent per label
        assertFalse(jvm.isSuspicious("пример.example.com"))
    }

    @Test fun customSpoofDetectorIsConsulted() {
        val flagAll = object : SpoofDetector {
            override fun isSuspicious(unicodeHost: String) = unicodeHost == "example.com"
        }
        assertTrue(PUNYCODE_OR_LOOKALIKE in LinkSafety.analyze("https://example.com", flagAll).warnings)
        assertTrue(LinkSafety.analyze("https://example.com").warnings.isEmpty())
        val throwing = object : SpoofDetector {
            override fun isSuspicious(unicodeHost: String): Boolean = throw IllegalStateException("boom")
        }
        assertTrue(LinkSafety.analyze("https://example.com", throwing).warnings.isEmpty())
    }

    @Test fun blockedSchemes() {
        for (u in listOf(
            "intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;end",
            "intent:#Intent;action=android.intent.action.VIEW;end",
            "file:///sdcard/secret.txt", "content://com.android.contacts/contacts", "javascript:alert(1)",
            "data:text/html;base64,PHNjcmlwdD4=", "JaVaScRiPt:alert(1)", "java\tscript:alert(1)", "  INTENT:#Intent;end", "vbscript:x",
        )) {
            val r = a(u)
            assertTrue("$u", r.isBlocked)
            assertEquals(setOf(BLOCKED_SCHEME), r.warnings)
            assertNull(r.host)
            assertNull(r.registrableDomain)
        }
    }

    @Test fun nonWebSchemes() {
        val ftp = a("ftp://files.example.com/x")
        assertEquals(setOf(NON_WEB_SCHEME), ftp.warnings)
        assertEquals("example.com", ftp.registrableDomain)
        assertEquals(setOf(NON_WEB_SCHEME), a("market://details?id=com.example").warnings)
        assertNull(a("market:details?id=x").host)
        assertEquals(setOf(NON_WEB_SCHEME), a("myapp://open/thing").warnings)
        assertEquals("host.example", a("custom://host.example/x").host)
        assertFalse(a("custom://host.example/x").isBlocked)
    }

    @Test fun schemeTolerance() {
        assertEquals("evil.example", a("https:/evil.example").registrableDomain)
        assertEquals("evil.example", a("https:\\\\evil.example").registrableDomain)
        assertEquals("evil.example", a("https:evil.example").registrableDomain)
        assertEquals("example.com", a("example.com/path").registrableDomain)
        assertTrue(a("example.com/path").warnings.isEmpty())
        assertEquals("example.com", a("  https://example.com  \n").registrableDomain)
        assertEquals("example.com", a("https://exam\tple.com").registrableDomain)
    }

    @Test fun percentEncodedHost() {
        assertEquals("example.com", a("https://ex%61mple.com").registrableDomain)
    }

    @Test fun portAndUserinfoCombined() {
        val r = a("https://paypal.com:secure@192.168.0.1:8080/login")
        assertTrue(USERINFO_TRICK in r.warnings)
        assertTrue(RAW_IP_HOST in r.warnings)
        assertEquals("192.168.0.1", r.registrableDomain)
    }

    @Test fun degenerateInputNeverThrows() {
        val inputs = listOf(
            "", " ", "https://", "https:///", "http://@", "http://:80", "https://.", "https://..", "https://a..b", "https://-.com",
            "https://[", "https://]", "://", "::::", "http://%", "http://%zz.com", "http://xn--.com", "http://xn--a.com", "http://" + "a".repeat(300) + ".com",
            "http://" + "a.".repeat(200) + "com", "\u0000", "https://\uD800.com", "https://例え.jp", "https://☃.net", "mailto:a@b.c", "tel:123",
            "https://exa mple.com", "https://?", "https://#", "https://@@", "http://0x", "http://0x.0x.0x.0x", "http://099.1.1.1",
            "http://99999999999999999999", "http://1.2.3.4.5", "http://999999999",
        )
        for (i in inputs) {
            val r = LinkSafety.analyze(i, jvm)
            assertEquals(i.trim(), r.url)
        }
    }

    @Test fun ipv4OverflowIsFlaggedNotCrashing() {
        assertTrue(RAW_IP_HOST in a("http://99999999999999999999").warnings)
        assertTrue(RAW_IP_HOST in a("http://1.2.3.4.5").warnings)
        assertTrue(RAW_IP_HOST in a("http://4294967296").warnings)
        assertEquals("255.255.255.255", a("http://4294967295").registrableDomain)
    }

    @Test fun combinedWarnings() {
        val r = a("http://bit.ly@xn--pple-43d.com/x")
        assertEquals(setOf(INSECURE_HTTP, USERINFO_TRICK, PUNYCODE_OR_LOOKALIKE), r.warnings)
    }
}
