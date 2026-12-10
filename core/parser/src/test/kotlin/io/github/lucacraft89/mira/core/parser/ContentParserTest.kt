// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ContentParserTest {

    private inline fun <reified T : ParsedContent> parsed(text: String, format: String? = null): T {
        val r = ContentParser.parse(text, format)
        assertTrue("expected ${T::class.simpleName} but got $r", r is T)
        return r as T
    }

    // ---- Wi-Fi ------------------------------------------------------------------------------

    @Test fun wifiBasicWpa() {
        val w = parsed<Wifi>("WIFI:T:WPA;S:HomeNet;P:secret123;;")
        assertEquals("HomeNet", w.ssid)
        assertEquals("secret123", w.password)
        assertEquals(WifiAuth.WPA, w.auth)
        assertFalse(w.hidden)
        assertTrue(w.shouldPersistToHistory)
        assertEquals(ContentType.WIFI, w.type)
    }

    @Test fun wifiAuthTypes() {
        assertEquals(WifiAuth.WPA2, parsed<Wifi>("WIFI:T:WPA2;S:a;P:b;;").auth)
        assertEquals(WifiAuth.WPA3, parsed<Wifi>("WIFI:T:WPA3;S:a;P:b;;").auth)
        assertEquals(WifiAuth.WPA3, parsed<Wifi>("WIFI:T:SAE;S:a;P:b;;").auth)
        assertEquals(WifiAuth.WEP, parsed<Wifi>("WIFI:T:WEP;S:a;P:abcde;;").auth)
        assertEquals(WifiAuth.NONE, parsed<Wifi>("WIFI:T:nopass;S:Cafe;;").auth)
        assertEquals(WifiAuth.NONE, parsed<Wifi>("WIFI:S:Cafe;;").auth)
        assertEquals(WifiAuth.WPA, parsed<Wifi>("WIFI:S:Cafe;P:pw;;").auth)
        assertEquals(WifiAuth.WPA2, parsed<Wifi>("WIFI:T:WPA/WPA2;S:a;P:b;;").auth)
    }

    @Test fun wifiEscapes() {
        val w = parsed<Wifi>("""WIFI:T:WPA;S:My\;Net\:2\,4\\G;P:p\;a\:s\\s\,w;;""")
        assertEquals("My;Net:2,4\\G", w.ssid)
        assertEquals("p;a:s\\s,w", w.password)
    }

    @Test fun wifiQuotedValues() {
        val w = parsed<Wifi>("""WIFI:T:WPA;S:"1234";P:"a;b:c";;""")
        assertEquals("1234", w.ssid)
        assertEquals("a;b:c", w.password)
    }

    @Test fun wifiHiddenAndOrder() {
        val w = parsed<Wifi>("WIFI:S:x;H:true;P:pw;T:WPA;;")
        assertTrue(w.hidden)
        assertEquals("pw", w.password)
        assertFalse(parsed<Wifi>("WIFI:S:x;H:false;T:nopass;;").hidden)
    }

    @Test fun wifiLowercasePrefixAndTruncated() {
        assertEquals("a", parsed<Wifi>("wifi:T:WPA;S:a;P:b").ssid)
        assertEquals("a", parsed<Wifi>("WIFI:S:a").ssid)
        assertEquals("b", parsed<Wifi>("WIFI:S:a;P:b").password)
    }

    @Test fun wifiMissingSsidIsPlainText() {
        assertTrue(ContentParser.parse("WIFI:T:WPA;P:x;;") is PlainText)
        assertTrue(ContentParser.parse("WIFI:") is PlainText)
        assertTrue(ContentParser.parse("WIFI:T:WPA;S:;;") is PlainText)
    }

    @Test fun wifiUnicodeSsid() {
        val w = parsed<Wifi>("WIFI:T:WPA;S:カフェ ☕;P:пароль;;")
        assertEquals("カフェ ☕", w.ssid)
        assertEquals("пароль", w.password)
    }

    @Test fun wifiRedaction() {
        val w = parsed<Wifi>("""WIFI:T:WPA;S:Net;P:s3cr;et;;""")
        val r = w.redactedForStorage()
        assertEquals(Wifi.MASK, r.password)
        assertFalse(r.raw.contains("s3cr"))
        assertTrue(r.raw.contains(Wifi.MASK))
        assertEquals("Net", r.ssid)
        // Redacted raw still parses as a Wi-Fi network
        val again = parsed<Wifi>(r.raw)
        assertEquals("Net", again.ssid)
        assertEquals(Wifi.MASK, again.password)
        assertFalse(w.toString().contains("s3cr"))
        assertFalse(w.displayText.contains("s3cr"))
    }

    @Test fun wifiRedactionOpenNetworkUnchanged() {
        val w = parsed<Wifi>("WIFI:T:nopass;S:Cafe;;")
        assertEquals(w, w.redactedForStorage())
    }

    @Test fun wifiRedactionEscapesSurvive() {
        val w = parsed<Wifi>("""WIFI:T:WPA;S:a\;b;P:x;;""")
        assertEquals("a;b", parsed<Wifi>(w.redactedForStorage().raw).ssid)
    }

    // ---- vCard -------------------------------------------------------------------------------

    @Test fun vcard21() {
        val v = """
            BEGIN:VCARD
            VERSION:2.1
            N:Doe;John;;;
            FN:John Doe
            ORG:Acme Corp
            TITLE:Engineer
            TEL;CELL:+1 555 0100
            TEL;WORK;VOICE:+1 555 0199
            EMAIL;INTERNET:john@acme.example
            ADR;WORK:;;1 Main St;Springfield;IL;62701;USA
            URL:http://acme.example
            END:VCARD
        """.trimIndent()
        val c = parsed<Contact>(v)
        assertEquals("John Doe", c.name)
        assertEquals("Acme Corp", c.organization)
        assertEquals("Engineer", c.title)
        assertEquals(listOf("+1 555 0100", "+1 555 0199"), c.phones)
        assertEquals(listOf("john@acme.example"), c.emails)
        assertEquals(listOf("1 Main St, Springfield, IL, 62701, USA"), c.addresses)
        assertEquals(listOf("http://acme.example"), c.urls)
    }

    @Test fun vcard21QuotedPrintableWithSoftBreak() {
        val v = "BEGIN:VCARD\r\nVERSION:2.1\r\n" +
            "N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:M=C3=BCller;J=C3=BCrgen\r\n" +
            "NOTE;ENCODING=QUOTED-PRINTABLE;CHARSET=UTF-8:Line one=0ALine=\r\n two\r\n" +
            "TEL;CELL:123\r\nEND:VCARD"
        val c = parsed<Contact>(v)
        assertEquals("Jürgen Müller", c.name)
        assertEquals("Line one\nLine two", c.note)
    }

    @Test fun vcard21QuotedPrintableLatin1() {
        val v = "BEGIN:VCARD\nVERSION:2.1\nFN;CHARSET=ISO-8859-1;ENCODING=QUOTED-PRINTABLE:Ren=E9\nEND:VCARD"
        assertEquals("René", parsed<Contact>(v).name)
    }

    @Test fun vcard30WithFoldedLines() {
        val v = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Jane\r\n  Smith\r\nORG:Foo\\, Inc.;Sales\r\n" +
            "TEL;TYPE=CELL,VOICE:+44 20 7946 0958\r\nEMAIL;TYPE=INTERNET,PREF:jane@\r\n foo.example\r\n" +
            "NOTE:Hello\\nWorld\\; ok\r\nitem1.URL:https://foo.example\r\nEND:VCARD\r\n"
        val c = parsed<Contact>(v)
        assertEquals("Jane Smith", c.name)
        assertEquals("Foo, Inc., Sales", c.organization)
        assertEquals(listOf("+44 20 7946 0958"), c.phones)
        assertEquals(listOf("jane@foo.example"), c.emails)
        assertEquals("Hello\nWorld; ok", c.note)
        assertEquals(listOf("https://foo.example"), c.urls)
    }

    @Test fun vcard40() {
        val v = """
            BEGIN:VCARD
            VERSION:4.0
            N:Nakamura;Aiko;;Dr.;PhD
            TEL;VALUE=uri;TYPE="cell,voice":tel:+81-90-1234-5678
            EMAIL:aiko@example.jp
            ADR;TYPE=home:;;1-2-3 Shibuya;Tokyo;;150-0002;Japan
            END:VCARD
        """.trimIndent()
        val c = parsed<Contact>(v)
        assertEquals("Dr. Aiko Nakamura PhD", c.name)
        assertEquals(listOf("+81-90-1234-5678"), c.phones)
        assertEquals(listOf("1-2-3 Shibuya, Tokyo, 150-0002, Japan"), c.addresses)
    }

    @Test fun vcardOnlyFirstCardAndNoNameFromNOnly() {
        val v = "BEGIN:VCARD\nVERSION:3.0\nN:A;B\nEND:VCARD\nBEGIN:VCARD\nFN:Second\nEND:VCARD"
        assertEquals("B A", parsed<Contact>(v).name)
    }

    @Test fun vcardTruncatedKeepsPartial() {
        val c = parsed<Contact>("BEGIN:VCARD\nVERSION:3.0\nFN:Partial\nTEL:555")
        assertEquals("Partial", c.name)
        assertEquals(listOf("555"), c.phones)
    }

    @Test fun vcardEmptyIsPlainText() {
        assertTrue(ContentParser.parse("BEGIN:VCARD") is PlainText)
        assertTrue(ContentParser.parse("BEGIN:VCARD\nVERSION:3.0\nEND:VCARD") is PlainText)
    }

    @Test fun vcardGroupPrefixAndLowercaseProps() {
        val c = parsed<Contact>("begin:vcard\nversion:3.0\nitem1.tel;type=cell:999\nfn:Low\nend:vcard")
        assertEquals("Low", c.name)
        assertEquals(listOf("999"), c.phones)
    }

    @Test fun vcardQuotedParamContainingColon() {
        val c = parsed<Contact>("BEGIN:VCARD\nVERSION:4.0\nFN:X\nTEL;PREF=1;LABEL=\"a:b;c\":555\nEND:VCARD")
        assertEquals(listOf("555"), c.phones)
    }

    @Test fun mecard() {
        val c = parsed<Contact>("MECARD:N:Owen,Sean;TEL:+1-555-0100;TEL:555-0111;EMAIL:sean@x.example;URL:https\\://x.example;ADR:,,123 Main St,Town,,,;ORG:X;NOTE:hi\\;there;;")
        assertEquals("Sean Owen", c.name)
        assertEquals(listOf("+1-555-0100", "555-0111"), c.phones)
        assertEquals(listOf("sean@x.example"), c.emails)
        assertEquals(listOf("https://x.example"), c.urls)
        assertEquals(listOf("123 Main St, Town"), c.addresses)
        assertEquals("X", c.organization)
        assertEquals("hi;there", c.note)
    }

    @Test fun mecardNameWithoutComma() {
        assertEquals("Madonna", parsed<Contact>("MECARD:N:Madonna;;").name)
    }

    @Test fun mecardTruncatedAndEmpty() {
        assertEquals(listOf("123"), parsed<Contact>("MECARD:N:A,B;TEL:123").phones)
        assertTrue(ContentParser.parse("MECARD:") is PlainText)
        assertTrue(ContentParser.parse("MECARD:;;") is PlainText)
    }

    // ---- Calendar ----------------------------------------------------------------------------

    @Test fun veventUtc() {
        val v = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            SUMMARY:Team sync
            DTSTART:20250310T143000Z
            DTEND:20250310T153000Z
            LOCATION:Room 4\, 2nd floor
            DESCRIPTION:Agenda:\n- one\n- two
            BEGIN:VALARM
            DESCRIPTION:Reminder
            END:VALARM
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val e = parsed<CalendarEvent>(v)
        assertEquals("Team sync", e.summary)
        assertEquals(EventDateTime(LocalDate.of(2025, 3, 10), LocalTime.of(14, 30), true, null), e.start)
        assertEquals(LocalTime.of(15, 30), e.end!!.time)
        assertFalse(e.start!!.allDay)
        assertEquals("Room 4, 2nd floor", e.location)
        assertEquals("Agenda:\n- one\n- two", e.description)
        assertEquals(1741617000L, e.start!!.toInstant(ZoneId.of("Asia/Tokyo")).epochSecond)
    }

    @Test fun veventAllDay() {
        val e = parsed<CalendarEvent>("BEGIN:VEVENT\nSUMMARY:Holiday\nDTSTART;VALUE=DATE:20251225\nDTEND;VALUE=DATE:20251226\nEND:VEVENT")
        assertTrue(e.start!!.allDay)
        assertEquals(LocalDate.of(2025, 12, 25), e.start!!.date)
        assertEquals(LocalDate.of(2025, 12, 26), e.end!!.date)
        // bare date without VALUE=DATE is also all-day
        assertTrue(parsed<CalendarEvent>("BEGIN:VEVENT\nDTSTART:20251225\nEND:VEVENT").start!!.allDay)
    }

    @Test fun veventTzidAndFloating() {
        val e = parsed<CalendarEvent>("BEGIN:VEVENT\nSUMMARY:x\nDTSTART;TZID=Europe/Rome:20250601T090000\nDTEND:20250601T100000\nEND:VEVENT")
        assertEquals("Europe/Rome", e.start!!.tzid)
        assertFalse(e.start!!.utc)
        assertNull(e.end!!.tzid)
        assertEquals(7 * 3600L, e.start!!.toInstant(ZoneId.of("UTC")).epochSecond - LocalDate.of(2025, 6, 1).atStartOfDay(ZoneId.of("UTC")).toEpochSecond())
        assertEquals(9 * 3600L - 2 * 3600L, e.start!!.toInstant(ZoneId.of("UTC")).epochSecond - LocalDate.of(2025, 6, 1).atStartOfDay(ZoneId.of("UTC")).toEpochSecond())
    }

    @Test fun veventFoldedAndIsoStyleDates() {
        val e = parsed<CalendarEvent>("BEGIN:VEVENT\r\nSUMMARY:Long\r\n  title here\r\nDTSTART:2025-06-01T09:00:00Z\r\nEND:VEVENT")
        assertEquals("Long title here", e.summary)
        assertEquals(LocalTime.of(9, 0), e.start!!.time)
    }

    @Test fun veventBadDatesAndTruncated() {
        val e = parsed<CalendarEvent>("BEGIN:VEVENT\nSUMMARY:Oops\nDTSTART:notadate\nDTEND:20251340T000000")
        assertEquals("Oops", e.summary)
        assertNull(e.start)
        assertNull(e.end)
        assertTrue(ContentParser.parse("BEGIN:VEVENT") is PlainText)
        assertTrue(ContentParser.parse("BEGIN:VCALENDAR\nVERSION:2.0\nEND:VCALENDAR") is PlainText)
    }

    // ---- tel / sms / mailto -----------------------------------------------------------------

    @Test fun phone() {
        assertEquals("+39 06 1234", parsed<Phone>("tel:+39%2006%201234").number)
        assertEquals("+15551234567", parsed<Phone>("TEL:+15551234567").number)
        assertTrue(ContentParser.parse("tel:") is PlainText)
    }

    @Test fun sms() {
        val a = parsed<Sms>("sms:+15551234567?body=Hello%20there")
        assertEquals(listOf("+15551234567"), a.numbers)
        assertEquals("Hello there", a.body)
        val b = parsed<Sms>("SMSTO:+15551234567:See you at 5: ok?")
        assertEquals("+15551234567", b.number)
        assertEquals("See you at 5: ok?", b.body)
        val c = parsed<Sms>("smsto:123")
        assertNull(c.body)
        val d = parsed<Sms>("sms:111,222?body=x")
        assertEquals(listOf("111", "222"), d.numbers)
        assertEquals("hi", parsed<Sms>("sms:555&body=hi").body)
        assertEquals("Hey", parsed<Sms>("sms:?body=Hey").body)
        assertTrue(ContentParser.parse("sms:") is PlainText)
    }

    @Test fun mailto() {
        val e = parsed<Email>("mailto:a@x.example,b@x.example?subject=Hello%20World&body=Line1%0ALine2&cc=c@x.example&bcc=d@x.example")
        assertEquals(listOf("a@x.example", "b@x.example"), e.to)
        assertEquals("Hello World", e.subject)
        assertEquals("Line1\nLine2", e.body)
        assertEquals(listOf("c@x.example"), e.cc)
        assertEquals(listOf("d@x.example"), e.bcc)
        assertEquals("a+b@x.example", parsed<Email>("mailto:a+b@x.example").to.single())
        assertEquals("Hi", parsed<Email>("MAILTO:?subject=Hi").subject)
        assertTrue(ContentParser.parse("mailto:") is PlainText)
    }

    @Test fun matmsg() {
        val e = parsed<Email>("MATMSG:TO:someone@example.com;SUB:Hello\\; world;BODY:Body: text;;")
        assertEquals(listOf("someone@example.com"), e.to)
        assertEquals("Hello; world", e.subject)
        assertEquals("Body: text", e.body)
        assertTrue(ContentParser.parse("MATMSG:") is PlainText)
        assertEquals(listOf("a@b.c"), parsed<Email>("MATMSG:TO:a@b.c").to)
    }

    // ---- geo -----------------------------------------------------------------------------------

    @Test fun geo() {
        val g = parsed<Geo>("geo:37.786971,-122.399677")
        assertEquals(37.786971, g.latitude!!, 1e-9)
        assertEquals(-122.399677, g.longitude!!, 1e-9)
        assertNull(g.query)
        val a = parsed<Geo>("geo:48.8584,2.2945,35;u=10")
        assertEquals(35.0, a.altitude!!, 0.0)
        val q = parsed<Geo>("geo:0,0?q=Eiffel+Tower%2C+Paris")
        assertEquals("Eiffel Tower, Paris", q.query)
        assertEquals(0.0, q.latitude!!, 0.0)
        val qc = parsed<Geo>("geo:0,0?q=48.8584,2.2945(Eiffel Tower)")
        assertEquals(48.8584, qc.latitude!!, 1e-9)
        assertEquals("Eiffel Tower", qc.query)
        val only = parsed<Geo>("geo:?q=Pizza")
        assertNull(only.latitude)
        assertEquals("Pizza", only.query)
    }

    @Test fun geoInvalid() {
        assertTrue(ContentParser.parse("geo:") is PlainText)
        assertTrue(ContentParser.parse("geo:abc,def") is PlainText)
        assertTrue(ContentParser.parse("geo:91,0") is PlainText)
        assertTrue(ContentParser.parse("geo:0,181") is PlainText)
        assertTrue(ContentParser.parse("geo:12") is PlainText)
    }

    // ---- payments ------------------------------------------------------------------------------

    private val epcV2 = "BCD\n002\n1\nSCT\nBHBLDEHHXXX\nRed Cross of Elbonia\nDE71110220330123456789\nEUR123.45\nCHAR\n\nInvoice 2024-17\nThanks"

    @Test fun epcV2() {
        val p = parsed<Payment.Epc>(epcV2)
        assertEquals("002", p.version)
        assertEquals("Red Cross of Elbonia", p.beneficiary)
        assertEquals("DE71110220330123456789", p.iban)
        assertTrue(p.ibanValid)
        assertEquals("BHBLDEHHXXX", p.bic)
        assertEquals(BigDecimal("123.45"), p.amount)
        assertEquals("EUR", p.currency)
        assertEquals("CHAR", p.purpose)
        assertNull(p.reference)
        assertEquals("Invoice 2024-17", p.remittance)
        assertEquals("Thanks", p.information)
        assertEquals(ContentType.PAYMENT, p.type)
    }

    @Test fun epcV1WithCrlfAndStructuredReference() {
        val t = "BCD\r\n001\r\n1\r\nSCT\r\nGENODEF1JEV\r\nMax Mustermann\r\nDE89 3704 0044 0532 0130 00\r\nEUR10\r\n\r\nRF18539007547034\r\n\r\n"
        val p = parsed<Payment.Epc>(t)
        assertEquals("001", p.version)
        assertEquals("DE89370400440532013000", p.iban)
        assertTrue(p.ibanValid)
        assertEquals(BigDecimal("10"), p.amount)
        assertEquals("RF18539007547034", p.reference)
        assertNull(p.remittance)
    }

    @Test fun epcMinimalNoAmountNoBic() {
        val p = parsed<Payment.Epc>("BCD\n002\n1\nSCT\n\nAcme\nGB82WEST12345698765432")
        assertNull(p.amount)
        assertNull(p.bic)
        assertEquals("EUR", p.currency)
        assertTrue(p.ibanValid)
    }

    @Test fun epcInvalidIbanFlaggedAndCommaAmount() {
        val p = parsed<Payment.Epc>("BCD\n002\n1\nSCT\n\nAcme\nDE00000000000000000000\nEUR1,50")
        assertFalse(p.ibanValid)
        assertEquals(BigDecimal("1.50"), p.amount)
    }

    @Test fun epcTruncatedAndMalformed() {
        assertTrue(ContentParser.parse("BCD\n002\n1\nSCT\nBIC\nName") is PlainText) // no IBAN
        assertTrue(ContentParser.parse("BCD") is PlainText)
        assertTrue(ContentParser.parse("BCDXYZ") is PlainText)
        assertTrue(ContentParser.parse("BCD\n002\n1\nXXX\nB\nN\nDE89370400440532013000") is PlainText)
        // garbage amount is dropped, rest kept
        assertNull(parsed<Payment.Epc>("BCD\n002\n1\nSCT\nB\nN\nDE89370400440532013000\nEURabc").amount)
    }

    @Test fun bitcoinUri() {
        val p = parsed<Payment.Crypto>("bitcoin:175tWpb8K1S7NmH4Zx6rewF9WQrcZv245W?amount=0.5&label=Luke-Jr&message=Donation%20for%20project")
        assertEquals("bitcoin", p.scheme)
        assertEquals("175tWpb8K1S7NmH4Zx6rewF9WQrcZv245W", p.address)
        assertEquals("0.5", p.amount)
        assertEquals("Luke-Jr", p.label)
        assertEquals("Donation for project", p.message)
    }

    @Test fun ethereumAndLitecoinUris() {
        val e = parsed<Payment.Crypto>("ethereum:0xfb6916095ca1df60bb79Ce92ce3ea74c37c5d359@1?value=2.014e18")
        assertEquals("0xfb6916095ca1df60bb79Ce92ce3ea74c37c5d359", e.address)
        assertEquals("2.014e18", e.amount)
        val pay = parsed<Payment.Crypto>("ethereum:pay-0xabc/transfer?address=0xdef&uint256=1")
        assertEquals("0xabc", pay.address)
        assertEquals("0xdef", pay.params["address"])
        val l = parsed<Payment.Crypto>("litecoin:LdP8Qox1VAhCzLJNqrr74YovaWYyNBUWvL?amount=1.2")
        assertEquals("1.2", l.amount)
        assertEquals("BITCOIN", parsed<Payment.Crypto>("BITCOIN:abc").scheme.uppercase())
    }

    @Test fun cryptoMalformed() {
        assertTrue(ContentParser.parse("bitcoin:") is PlainText)
        assertTrue(ContentParser.parse("bitcoin:?amount=1") is PlainText)
        assertEquals("addr", parsed<Payment.Crypto>("bitcoin:addr?amount").address)
    }

    // ---- OTP / passkey ---------------------------------------------------------------------------

    @Test fun otpTotp() {
        val o = parsed<Otp>("otpauth://totp/ACME%20Co:john@acme.example?secret=HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ&issuer=ACME%20Co&algorithm=SHA1&digits=6&period=30")
        assertEquals(OtpKind.TOTP, o.kind)
        assertEquals("ACME Co", o.issuer)
        assertEquals("john@acme.example", o.account)
        assertEquals("HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ", o.secret)
        assertEquals(6, o.digits)
        assertEquals(30, o.period)
        assertEquals("SHA1", o.algorithm)
        assertFalse(o.shouldPersistToHistory)
        assertEquals("ACME Co (john@acme.example) ••••••", o.masked)
        assertEquals(o.masked, o.displayText)
        assertFalse(o.toString().contains("HXDMVJ"))
        assertFalse(o.masked.contains("HXDMVJ"))
        assertFalse(o.toString().contains("otpauth"))
    }

    @Test fun otpHotpAndLabelOnly() {
        val o = parsed<Otp>("otpauth://hotp/user@example.com?secret=ABC&counter=5")
        assertEquals(OtpKind.HOTP, o.kind)
        assertNull(o.issuer)
        assertEquals("user@example.com", o.account)
        assertEquals(5L, o.counter)
        assertEquals("user@example.com ••••••", o.masked)
        // issuer in label only, encoded colon
        assertEquals("GitHub", parsed<Otp>("otpauth://totp/GitHub%3Aoctocat?secret=A").issuer)
    }

    @Test fun otpMalformedStillOtpNeverPlainText() {
        for (t in listOf("otpauth://", "otpauth://totp", "otpauth://totp/", "otpauth://weird/x?secret=S", "OTPAUTH://TOTP/a?secret=S", "otpauth:")) {
            val r = ContentParser.parse(t)
            assertTrue("$t -> $r", r is Otp)
            assertFalse(r.shouldPersistToHistory)
        }
        assertEquals("2FA code ••••••", parsed<Otp>("otpauth://totp").masked)
    }

    @Test fun otpMigration() {
        val o = parsed<Otp>("otpauth-migration://offline?data=CjEKCkhlbGxvId6tvu8SGEV4YW1wbGU6YWxpY2VAZ29vZ2xlLmNvbSAB")
        assertEquals(OtpKind.MIGRATION, o.kind)
        assertFalse(o.shouldPersistToHistory)
        assertFalse(o.toString().contains("CjEK"))
        assertFalse(o.masked.contains("CjEK"))
    }

    @Test fun passkey() {
        val p = parsed<Passkey>("FIDO:/123456789012345678901234567890")
        assertFalse(p.shouldPersistToHistory)
        assertEquals(ContentType.PASSKEY, p.type)
        assertFalse(p.toString().contains("1234"))
        assertFalse(p.displayText.contains("1234"))
        assertTrue(ContentParser.parse("fido:/1") is Passkey)
    }

    // ---- barcodes & plain text ------------------------------------------------------------------------

    @Test fun barcodes() {
        for ((fmt, canon) in listOf(
            "EAN_13" to "EAN_13", "EAN-13" to "EAN_13", "UPC_A" to "UPC_A", "UPC_E" to "UPC_E",
            "CODE_128" to "CODE_128", "Code128" to "CODE_128", "CODE_39" to "CODE_39", "ITF" to "ITF",
            "CODABAR" to "CODABAR", "DATA_BAR" to "DATA_BAR", "DataBarExpanded" to "DATA_BAR_EXPANDED", "EAN_8" to "EAN_8",
        )) {
            val b = parsed<Barcode>("  4006381333931 ", fmt)
            assertEquals(canon, b.format)
            assertEquals("4006381333931", b.number)
            assertTrue(b.shouldPersistToHistory)
            assertEquals(ContentType.BARCODE, b.type)
        }
        assertEquals("EAN 13", parsed<Barcode>("1", "EAN_13").formatLabel)
    }

    @Test fun oneDFormatTakesPrecedenceOverContent() {
        assertTrue(ContentParser.parse("https://example.com", "CODE_128") is Barcode)
    }

    @Test fun twoDFormatsAreParsedByContent() {
        assertTrue(ContentParser.parse("https://example.com", "QR_CODE") is Url)
        assertTrue(ContentParser.parse("hello", "DATA_MATRIX") is PlainText)
        assertTrue(ContentParser.parse("hello", "garbage") is PlainText)
    }

    @Test fun plainText() {
        assertEquals("hello world", parsed<PlainText>("  hello world \n").raw)
        assertTrue(ContentParser.parse("Note: remember the milk") is PlainText)
        assertTrue(ContentParser.parse("example.com") is Url)
        assertTrue(ContentParser.parse("Content: stuff") is PlainText)
        assertTrue(ContentParser.parse("") is PlainText)
        assertTrue(ContentParser.parse("   ") is PlainText)
        assertTrue(ContentParser.parse("", "EAN_13") is PlainText)
    }

    @Test fun urlDetection() {
        assertEquals("https://example.com/a?b=c#d", parsed<Url>("  https://example.com/a?b=c#d\n").url)
        assertTrue(ContentParser.parse("HTTP://EXAMPLE.COM") is Url)
        assertTrue(ContentParser.parse("ftp://files.example.com/x") is Url)
        assertTrue(ContentParser.parse("market://details?id=com.x") is Url)
        assertTrue(ContentParser.parse("intent://scan/#Intent;scheme=zxing;end") is Url)
        assertTrue(ContentParser.parse("javascript:alert(1)") is Url)
        assertTrue(ContentParser.parse("file:///etc/passwd") is Url)
        assertTrue(ContentParser.parse("content://contacts/people") is Url)
        assertTrue(ContentParser.parse("https://exämple.com/ü") is Url)
        // multi-line text that merely starts with a URL is plain text
        assertTrue(ContentParser.parse("https://a.example\nsecond line") is PlainText)
    }

    // ---- robustness ------------------------------------------------------------------------------

    @Test fun neverThrowsOnGarbage() {
        val prefixes = listOf(
            "WIFI:", "MECARD:", "BEGIN:VCARD", "BEGIN:VEVENT", "BEGIN:VCALENDAR", "tel:", "sms:", "smsto:", "mailto:", "MATMSG:",
            "geo:", "BCD", "bitcoin:", "ethereum:", "otpauth://", "otpauth-migration://", "FIDO:/", "http://", "https://", "intent:",
            "%", "\\", ";;;", "::::",
        )
        val tails = listOf(
            "", ";", ":", "\\", "\"", "%", "%zz", "%E4%B8", "\u0000", "\uD83D", "=", "?", "&&&", "\n\n\n", " \t ", "BEGIN:", "END:VCARD",
            ";;;;;;;;;;;", "a".repeat(5000), "\\".repeat(51), "=\n=\n=\n", "%".repeat(100), "🎉", "T:;S:;P:;", "DTSTART:", "[", "[::1", "@@@@",
        )
        val formats = listOf(null, "QR_CODE", "EAN_13", "")
        var n = 0
        for (p in prefixes) for (t in tails) for (f in formats) {
            val r = ContentParser.parse(p + t, f)
            assertNotNull(r)
            r.toString(); r.displayText; r.redactedForStorage(); r.shouldPersistToHistory; r.type
            n++
        }
        assertTrue(n > 1000)
    }

    @Test fun neverThrowsOnLoneSurrogatesAndHugeInput() {
        ContentParser.parse("𐀀\uD800")
        ContentParser.parse("WIFI:S:" + "\\".repeat(100_001))
        ContentParser.parse("BEGIN:VCARD\n" + "TEL:1\n".repeat(20_000) + "END:VCARD")
    }

    @Test fun secretTypesNeverPersist() {
        val secrets = listOf("otpauth://totp/a?secret=X", "FIDO:/123")
        secrets.forEach { assertFalse(ContentParser.parse(it).shouldPersistToHistory) }
        val others = listOf("hello", "https://a.example", "WIFI:S:a;;", "tel:1", "geo:1,2", "mailto:a@b.c")
        others.forEach { assertTrue(ContentParser.parse(it).shouldPersistToHistory) }
    }

    @Test fun unicodeEdgeCases() {
        assertEquals("Zoë 🎉", parsed<Contact>("BEGIN:VCARD\nVERSION:3.0\nFN:Zoë 🎉\nEND:VCARD").name)
        assertEquals("日本語タイトル", parsed<CalendarEvent>("BEGIN:VEVENT\nSUMMARY:日本語タイトル\nEND:VEVENT").summary)
        assertEquals("Café", parsed<Email>("mailto:a@b.c?subject=Caf%C3%A9").subject)
        // invalid UTF-8 percent sequence must not throw
        ContentParser.parse("mailto:a@b.c?subject=%FF%FE")
        assertEquals("עברית", parsed<PlainText>("עברית").raw)
        assertEquals("‮evil", parsed<PlainText>("‮evil").raw)
    }

    // ---- Links without a scheme -------------------------------------------------------------

    @Test fun bareLinksAreUrls() {
        listOf(
            "example.com", "www.example.com", "example.com/path?q=1#x", "sub.example.co.uk",
            "t.me/somebody", "192.168.1.1:8080", "192.168.1.1/admin", "example.com:8443", "bücher.de",
            "run.sh/install", "  example.org  ",
        ).forEach { assertEquals(it, it.trim(), parsed<Url>(it).raw) }
    }

    @Test fun bareNonLinksStayText() {
        listOf(
            "hello", "hello world", "file.txt", "notes.md", "run.sh", "archive.zip", "v1.2.3", "3.14", "e.g.",
            "user@example.com", "example.com is great", "192.168.1.1", "999.1.1.1:80", "foo.invalidtld", "a.b",
            "example.com\nsecond line",
        ).forEach { parsed<PlainText>(it) }
    }

    @Test fun bareLinkAnalysisGetsNoScheme() {
        val a = LinkSafety.analyze(parsed<Url>("www.example.com/x").url)
        assertNull(a.scheme)
        assertEquals("example.com", a.registrableDomain)
    }
}
