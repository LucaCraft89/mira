// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicSuffixListTest {
    // The canonical test rules from publicsuffix.org (wildcard + exception).
    private val list = PublicSuffixList.parse(
        """
        // comment
        com
        jp
        ac.jp
        kyoto.jp
        ide.kyoto.jp
        *.kobe.jp
        !city.kobe.jp
        *.ck
        !www.ck
        uk
        co.uk
        """.trimIndent(),
    )

    @Test fun normalRules() {
        assertEquals("example.com", list.registrableDomain("a.b.example.com"))
        assertEquals("example.co.uk", list.registrableDomain("www.example.co.uk"))
        assertEquals("example.ac.jp", list.registrableDomain("example.ac.jp"))
        assertEquals("b.ide.kyoto.jp", list.registrableDomain("a.b.ide.kyoto.jp"))
    }

    @Test fun suffixItselfHasNoRegistrableDomain() {
        assertNull(list.registrableDomain("com"))
        assertNull(list.registrableDomain("co.uk"))
        assertNull(list.registrableDomain("ide.kyoto.jp"))
    }

    @Test fun wildcards() {
        assertNull(list.registrableDomain("foo.kobe.jp")) // foo.kobe.jp is itself a suffix
        assertEquals("bar.foo.kobe.jp", list.registrableDomain("a.bar.foo.kobe.jp"))
        assertEquals("b.a.ck", list.registrableDomain("x.b.a.ck"))
        assertNull(list.registrableDomain("a.ck"))
    }

    @Test fun exceptions() {
        assertEquals("city.kobe.jp", list.registrableDomain("www.city.kobe.jp"))
        assertEquals("city.kobe.jp", list.registrableDomain("city.kobe.jp"))
        assertEquals("www.ck", list.registrableDomain("www.ck"))
        assertEquals("www.ck", list.registrableDomain("sub.www.ck"))
    }

    @Test fun defaultRuleForUnknownTld() {
        assertEquals("example.unknowntld", list.registrableDomain("www.example.unknowntld"))
        assertNull(list.registrableDomain("unknowntld"))
    }

    @Test fun malformed() {
        assertNull(list.registrableDomain(""))
        assertNull(list.registrableDomain("a..com"))
        assertEquals("example.com", list.registrableDomain("example.com."))
    }

    @Test fun bundledDefaultIsFullList() {
        val d = PublicSuffixList.default
        assertEquals("example.com", d.registrableDomain("www.example.com"))
        assertEquals("example.co.uk", d.registrableDomain("a.example.co.uk"))
        assertEquals("example.com.au", d.registrableDomain("example.com.au"))
        assertEquals("example.co.jp", d.registrableDomain("example.co.jp"))
        assertEquals("example.com.br", d.registrableDomain("example.com.br"))
        assertEquals("example.gov.uk", d.registrableDomain("x.example.gov.uk"))
        assertEquals("user.github.io", d.registrableDomain("user.github.io"))
        assertEquals("example.blogspot.com", d.registrableDomain("www.example.blogspot.com"))
        assertEquals("city.kobe.jp", d.registrableDomain("www.city.kobe.jp"))
        assertEquals("example.公司.cn", d.registrableDomain("www.example.公司.cn"))
        // Only the full list knows these; the emergency fallback does not.
        assertEquals("example.herokuapp.com", d.registrableDomain("example.herokuapp.com"))
        assertTrue(d.publicSuffixLength(listOf("example", "co", "uk")) == 2)
    }
}
