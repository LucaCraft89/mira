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
import org.junit.Assert.assertFalse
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

    // ---- location, event, payments ---------------------------------------------------------------

    @Test fun coordinatesAreTrimmedAndLocaleIndependent() {
        assertEquals("45.5", Payloads.coordinate(45.5))
        assertEquals("-0.000001", Payloads.coordinate(-0.000001))
        assertEquals("0", Payloads.coordinate(-0.0000001))
        assertEquals("12.345679", Payloads.coordinate(12.3456789))
        assertEquals("geo:48.8584,2.2945", Payloads.geo(48.8584, 2.2945))
        assertEquals("geo:0,0?q=1,2(Eiffel%20Tower)", Payloads.geo(1.0, 2.0, " Eiffel Tower "))
    }

    @Test fun ibanChecksum() {
        assertTrue(Payloads.ibanValid("DE89 3704 0044 0532 0130 00"))
        assertTrue(Payloads.ibanValid("gb82west12345698765432"))
        assertFalse(Payloads.ibanValid("DE89 3704 0044 0532 0130 01"))
        assertFalse(Payloads.ibanValid("1234"))
        assertFalse(Payloads.ibanValid("DE8937040044053201300!"))
    }

    @Test fun epcLayout() {
        val t = Payloads.epc("  Max  ", "de89 3704 0044 0532 0130 00", 5L, "a\n  b", "ABCDDEFF")
        assertEquals(
            "BCD\n002\n1\nSCT\nABCDDEFF\nMax\nDE89370400440532013000\nEUR0.05\n\n\na b",
            t,
        )
        assertEquals("BCD\n002\n1\nSCT\n\nMax\nDE89370400440532013000", Payloads.epc("Max", "DE89370400440532013000"))
        assertEquals(70, Payloads.epc("x".repeat(100), "DE89370400440532013000").lines()[5].length)
    }

    @Test fun cryptoParams() {
        assertEquals("bitcoin:abc?amount=1.5&label=A%20B", Payloads.crypto(CryptoCoin.BITCOIN, " abc ", "1.5", "A B"))
        assertEquals("litecoin:abc", Payloads.crypto(CryptoCoin.LITECOIN, "abc"))
        assertEquals("ethereum:0xabc?label=x", Payloads.crypto(CryptoCoin.ETHEREUM, "0xabc", "2", "x"))
    }

    @Test fun eventLayoutIsDeterministicWithFixedStampAndUid() {
        val t = Payloads.event(
            EventData("Hi", java.time.LocalDate.of(2026, 3, 4), java.time.LocalTime.of(9, 5)),
            stamp = java.time.Instant.parse("2026-01-01T00:00:00Z"), uid = "u1",
        )
        assertEquals(
            listOf(
                "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Mira//QR//EN", "BEGIN:VEVENT", "UID:u1",
                "DTSTAMP:20260101T000000Z", "DTSTART:20260304T090500", "SUMMARY:Hi", "END:VEVENT", "END:VCALENDAR",
            ).joinToString("\r\n"),
            t,
        )
    }
}
