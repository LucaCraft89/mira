// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import com.google.zxing.BarcodeFormat
import com.google.zxing.Result
import com.google.zxing.client.result.AddressBookParsedResult
import com.google.zxing.client.result.EmailAddressParsedResult
import com.google.zxing.client.result.ResultParser
import com.google.zxing.client.result.SMSParsedResult
import com.google.zxing.client.result.TelParsedResult
import com.google.zxing.client.result.WifiParsedResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PayloadsTest {
    private fun parse(s: String) = ResultParser.parseResult(Result(s, null, null, BarcodeFormat.QR_CODE))

    /** Reference unescaper for the WIFI: format, independent of the builder. */
    private fun parseWifi(s: String): Map<String, String> {
        require(s.startsWith("WIFI:"))
        val out = LinkedHashMap<String, String>()
        var i = 5
        val field = StringBuilder()
        val fields = ArrayList<String>()
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') { field.append(s[i + 1]); i += 2; continue }
            if (c == ';') { fields += field.toString(); field.clear() } else field.append(c)
            i++
        }
        for (f in fields) if (f.isNotEmpty()) out[f.substringBefore(':')] = f.substringAfter(':')
        return out
    }

    @Test fun wifiBasicFormat() {
        assertEquals("WIFI:T:WPA;S:Home;P:secret;;", Payloads.wifi("Home", "secret", WifiAuth.WPA))
        assertEquals("WIFI:T:WEP;S:Home;P:k;H:true;;", Payloads.wifi("Home", "k", WifiAuth.WEP, hidden = true))
        assertEquals("WIFI:T:nopass;S:Cafe;;", Payloads.wifi("Cafe", "ignored", WifiAuth.NONE))
    }

    @Test fun wifiEscapingRoundTrip() {
        val nasty = "a\\b;c,d:e\"f ünï"
        val p = Payloads.wifi(nasty, nasty.reversed(), WifiAuth.WPA, true)
        assertEquals("a\\\\b\\;c\\,d\\:e\\\"f ünï", Payloads.escapeWifi(nasty))
        val f = parseWifi(p)
        assertEquals("WPA", f["T"])
        assertEquals(nasty, f["S"])
        assertEquals(nasty.reversed(), f["P"])
        assertEquals("true", f["H"])
        val z = parse(p) as WifiParsedResult
        assertEquals(nasty, z.ssid)
        assertEquals(nasty.reversed(), z.password)
        assertTrue(z.isHidden)
    }

    @Test fun vCardRoundTrip() {
        val c = Contact(
            firstName = "Ada", lastName = "Love;lace", organization = "A, B", phone = "+39 333 1234567",
            email = "ada@example.com", url = "https://example.com", city = "London", note = "line1\nline2",
        )
        val s = Payloads.vCard(c)
        assertTrue(s.startsWith("BEGIN:VCARD\r\nVERSION:3.0\r\n"))
        assertTrue(s.endsWith("END:VCARD"))
        assertTrue(s.contains("N:Love\\;lace;Ada;;;"))
        assertTrue(s.contains("NOTE:line1\\nline2"))
        val z = parse(s) as AddressBookParsedResult
        assertEquals("+39 333 1234567", z.phoneNumbers!![0])
        assertEquals("ada@example.com", z.emails!![0])
        assertEquals("A, B", z.org)
    }

    @Test fun mailto() {
        val s = Payloads.mailto("a@b.com", "Hello World & más", "x=1\nline2")
        assertEquals("mailto:a@b.com?subject=Hello%20World%20%26%20m%C3%A1s&body=x%3D1%0Aline2", s)
        assertEquals("mailto:a@b.com", Payloads.mailto("a@b.com"))
        val z = parse(s) as EmailAddressParsedResult
        assertEquals("a@b.com", z.tos!![0])
        assertEquals("Hello World & más", z.subject)
        assertEquals("x=1\nline2", z.body)
    }

    @Test fun smsAndTel() {
        assertEquals("SMSTO:+39333123:Ciao: tutto bene?", Payloads.sms("+39 333 123", "Ciao: tutto bene?"))
        val z = parse(Payloads.sms("+39333123", "Hi")) as SMSParsedResult
        assertEquals("+39333123", z.numbers[0])
        assertEquals("Hi", z.body)
        assertEquals("tel:+39333123", Payloads.tel("+39 (333) 123"))
        assertEquals("+39333123", (parse(Payloads.tel("+39333123")) as TelParsedResult).number)
    }

    @Test fun url() {
        assertEquals("https://example.com/a", Payloads.url("  example.com/a "))
        assertEquals("http://x.org", Payloads.url("http://x.org"))
        assertEquals("mailto:a@b.c", Payloads.url("mailto:a@b.c"))
    }
}
