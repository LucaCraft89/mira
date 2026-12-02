// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import io.github.lucacraft89.mira.core.qrgen.CryptoCoin
import io.github.lucacraft89.mira.core.qrgen.EventData
import io.github.lucacraft89.mira.core.qrgen.Payloads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Everything the Create screen can write must be read back by the scanner's parser as the same thing. */
class CreatorRoundTripTest {
    private inline fun <reified T : ParsedContent> parsed(text: String): T {
        val r = ContentParser.parse(text, "QR_CODE")
        assertTrue("expected ${T::class.simpleName} but got $r for <$text>", r is T)
        return r as T
    }

    @Test fun geoPlain() {
        val g = parsed<Geo>(Payloads.geo(45.464211, 9.191383))
        assertEquals(45.464211, g.latitude!!, 1e-9)
        assertEquals(9.191383, g.longitude!!, 1e-9)
        assertNull(g.query)
    }

    @Test fun geoWithLabelAndNegativeCoordinates() {
        val g = parsed<Geo>(Payloads.geo(-33.8688, -151.2093, "Café (Sydney), AU"))
        assertEquals(-33.8688, g.latitude!!, 1e-9)
        assertEquals(-151.2093, g.longitude!!, 1e-9)
        assertEquals("Café (Sydney), AU", g.query)
    }

    @Test fun eventTimed() {
        val text = Payloads.event(
            EventData(
                summary = "Lunch; with, friends",
                startDate = LocalDate.of(2026, 12, 24), startTime = LocalTime.of(12, 30),
                endDate = LocalDate.of(2026, 12, 24), endTime = LocalTime.of(14, 0),
                location = "Piazza Duomo", description = "Line 1\nLine 2",
            ),
        )
        val e = parsed<CalendarEvent>(text)
        assertEquals("Lunch; with, friends", e.summary)
        assertEquals(LocalDate.of(2026, 12, 24), e.start!!.date)
        assertEquals(LocalTime.of(12, 30), e.start!!.time)
        assertEquals(LocalTime.of(14, 0), e.end!!.time)
        assertEquals("Piazza Duomo", e.location)
        assertEquals("Line 1\nLine 2", e.description)
    }

    @Test fun eventAllDayHasExclusiveEnd() {
        val text = Payloads.event(EventData("Trip", LocalDate.of(2026, 8, 1), endDate = LocalDate.of(2026, 8, 3)))
        val e = parsed<CalendarEvent>(text)
        assertTrue(e.start!!.allDay)
        assertEquals(LocalDate.of(2026, 8, 1), e.start!!.date)
        assertEquals(LocalDate.of(2026, 8, 4), e.end!!.date)
    }

    @Test fun eventWithoutValidEndOmitsIt() {
        val text = Payloads.event(
            EventData("x", LocalDate.of(2026, 1, 1), LocalTime.of(10, 0), LocalDate.of(2026, 1, 1), LocalTime.of(9, 0)),
        )
        assertNull(parsed<CalendarEvent>(text).end)
    }

    @Test fun epcWithAmount() {
        val text = Payloads.epc("Mario Rossi", "IT60 X054 2811 1010 0000 0123 456", 1234L, "Invoice 42")
        val p = parsed<Payment.Epc>(text)
        assertEquals("Mario Rossi", p.beneficiary)
        assertEquals("IT60X0542811101000000123456", p.iban)
        assertTrue(p.ibanValid)
        assertEquals(0, BigDecimal("12.34").compareTo(p.amount))
        assertEquals("EUR", p.currency)
        assertEquals("Invoice 42", p.remittance)
    }

    @Test fun epcWithoutAmountOrRemittance() {
        val p = parsed<Payment.Epc>(Payments.epcMinimal())
        assertNull(p.amount)
        assertNull(p.remittance)
    }

    @Test fun cryptoRoundTrip() {
        val c = parsed<Payment.Crypto>(
            Payloads.crypto(CryptoCoin.BITCOIN, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "0.015", "Mira & Co", "Thanks!"),
        )
        assertEquals("bitcoin", c.scheme)
        assertEquals("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", c.address)
        assertEquals("0.015", c.amount)
        assertEquals("Mira & Co", c.label)
        assertEquals("Thanks!", c.message)
    }

    @Test fun ethereumNeverWritesAnAmount() {
        val text = Payloads.crypto(CryptoCoin.ETHEREUM, "0x" + "ab".repeat(20), amount = "1")
        assertEquals("ethereum:0x" + "ab".repeat(20), text)
        assertNull(parsed<Payment.Crypto>(text).amount)
    }

    private object Payments {
        fun epcMinimal() = Payloads.epc("A", "DE89370400440532013000")
    }
}
