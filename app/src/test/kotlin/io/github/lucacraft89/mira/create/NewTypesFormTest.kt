// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.CryptoCoin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class NewTypesFormTest {
    private fun valid(type: CreateType, f: CreateForm): String =
        (FormValidator.payload(type, f) as PayloadResult.Valid).text

    private fun errors(type: CreateType, f: CreateForm): List<FormError> =
        (FormValidator.payload(type, f) as PayloadResult.Invalid).errors

    private fun kinds(type: CreateType, f: CreateForm) = errors(type, f).map { it.field to it.kind }

    @Test fun locationAcceptsCommaDecimalsAndRejectsOutOfRange() {
        assertEquals("geo:45.5,9.25", valid(CreateType.LOCATION, CreateForm(geoLatitude = "45,5", geoLongitude = " 9.25 ")))
        assertEquals(
            listOf(FormField.GEO_LATITUDE to FormErrorKind.INVALID_LATITUDE, FormField.GEO_LONGITUDE to FormErrorKind.INVALID_LONGITUDE),
            kinds(CreateType.LOCATION, CreateForm(geoLatitude = "91", geoLongitude = "181")),
        )
        assertEquals(
            listOf(FormField.GEO_LATITUDE to FormErrorKind.REQUIRED, FormField.GEO_LONGITUDE to FormErrorKind.REQUIRED),
            kinds(CreateType.LOCATION, CreateForm()),
        )
        assertEquals(FormErrorKind.INVALID_LATITUDE, errors(CreateType.LOCATION, CreateForm(geoLatitude = "abc", geoLongitude = "1"))[0].kind)
    }

    @Test fun eventNeedsTitleAndStart() {
        assertEquals(
            listOf(FormField.EVENT_TITLE to FormErrorKind.REQUIRED, FormField.EVENT_START to FormErrorKind.REQUIRED),
            kinds(CreateType.EVENT, CreateForm()),
        )
        // A timed event also needs a start time; an all-day one does not.
        val dateOnly = CreateForm(eventTitle = "x", eventStartDate = LocalDate.of(2026, 5, 1))
        assertEquals(listOf(FormField.EVENT_START to FormErrorKind.REQUIRED), kinds(CreateType.EVENT, dateOnly))
        assertTrue(valid(CreateType.EVENT, dateOnly.copy(eventAllDay = true)).contains("DTSTART;VALUE=DATE:20260501"))
    }

    @Test fun eventEndMustBeAfterStart() {
        val base = CreateForm(
            eventTitle = "x", eventStartDate = LocalDate.of(2026, 5, 1), eventStartTime = LocalTime.of(10, 0),
            eventEndDate = LocalDate.of(2026, 5, 1), eventEndTime = LocalTime.of(10, 0),
        )
        assertEquals(listOf(FormField.EVENT_END to FormErrorKind.END_BEFORE_START), kinds(CreateType.EVENT, base))
        assertEquals(
            listOf(FormField.EVENT_END to FormErrorKind.END_BEFORE_START),
            kinds(CreateType.EVENT, base.copy(eventEndDate = LocalDate.of(2026, 4, 30))),
        )
        assertTrue(valid(CreateType.EVENT, base.copy(eventEndTime = LocalTime.of(11, 0))).contains("DTEND:20260501T110000"))
        // Next-day end with an earlier clock time is fine.
        assertTrue(valid(CreateType.EVENT, base.copy(eventEndDate = LocalDate.of(2026, 5, 2), eventEndTime = LocalTime.of(9, 0))).contains("DTEND:20260502T090000"))
    }

    @Test fun sepaValidatesIbanAmountAndBic() {
        val ok = CreateForm(sepaName = "Mario Rossi", sepaIban = "IT60 X054 2811 1010 0000 0123 456", sepaAmount = "12,5")
        val text = valid(CreateType.SEPA, ok)
        assertTrue(text.startsWith("BCD\n002\n1\nSCT\n\nMario Rossi\nIT60X0542811101000000123456\nEUR12.50"))
        assertEquals(listOf(FormField.SEPA_IBAN to FormErrorKind.INVALID_IBAN), kinds(CreateType.SEPA, ok.copy(sepaIban = "IT60X0542811101000000123457")))
        assertEquals(
            listOf(FormField.SEPA_NAME to FormErrorKind.REQUIRED, FormField.SEPA_IBAN to FormErrorKind.REQUIRED),
            kinds(CreateType.SEPA, CreateForm()),
        )
        for (bad in listOf("0", "0,00", "-1", "1.234", "abc", "1e3")) {
            assertEquals(listOf(FormField.SEPA_AMOUNT to FormErrorKind.INVALID_AMOUNT), kinds(CreateType.SEPA, ok.copy(sepaAmount = bad)))
        }
        assertEquals(listOf(FormField.SEPA_BIC to FormErrorKind.INVALID_BIC), kinds(CreateType.SEPA, ok.copy(sepaBic = "xx")))
        assertTrue(valid(CreateType.SEPA, ok.copy(sepaAmount = "", sepaBic = "uncritmm")).contains("UNCRITMM"))
    }

    @Test fun sepaCentsParsing() {
        assertEquals(1L, FormValidator.sepaCents("0.01"))
        assertEquals(100_00L, FormValidator.sepaCents("100"))
        assertEquals(99_999_999_999L, FormValidator.sepaCents("999999999.99"))
        assertNull(FormValidator.sepaCents("1000000000"))
        assertNull(FormValidator.sepaCents(""))
    }

    @Test fun cryptoAddressRulesPerCoin() {
        val btc = CreateForm(cryptoCoin = CryptoCoin.BITCOIN, cryptoAddress = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")
        assertEquals("bitcoin:bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", valid(CreateType.CRYPTO, btc))
        // A pasted "bitcoin:" URI body does not double the scheme.
        assertEquals(
            "bitcoin:bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq",
            valid(CreateType.CRYPTO, btc.copy(cryptoAddress = "bitcoin:bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")),
        )
        assertEquals(listOf(FormField.CRYPTO_ADDRESS to FormErrorKind.INVALID_ADDRESS), kinds(CreateType.CRYPTO, btc.copy(cryptoAddress = "not an address")))
        val eth = CreateForm(cryptoCoin = CryptoCoin.ETHEREUM, cryptoAddress = "0x" + "a1".repeat(20), cryptoAmount = "5")
        assertEquals("ethereum:0x" + "a1".repeat(20), valid(CreateType.CRYPTO, eth)) // amount ignored: wei, not whole coins
        assertFalse(FormValidator.isValidCryptoAddress(CryptoCoin.ETHEREUM, "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"))
    }

    @Test fun cryptoAmountRules() {
        val f = CreateForm(cryptoCoin = CryptoCoin.LITECOIN, cryptoAddress = "ltc1qg9stkxrszkdqsuj92lm4c7akvk36zvhqw7p6ep")
        assertTrue(valid(CreateType.CRYPTO, f.copy(cryptoAmount = "0,5")).endsWith("?amount=0.5"))
        for (bad in listOf("0", "-1", "1.123456789", "x")) {
            assertEquals(listOf(FormField.CRYPTO_AMOUNT to FormErrorKind.INVALID_AMOUNT), kinds(CreateType.CRYPTO, f.copy(cryptoAmount = bad)))
        }
    }

    @Test fun nameHintsNeverLeakSecrets() {
        val f = CreateForm(sepaName = "Mario", sepaIban = "IT60X0542811101000000123456", cryptoAddress = "bc1qsecretaddress0000")
        assertEquals("Mario", FormValidator.nameHint(CreateType.SEPA, f))
        assertEquals("bitcoin", FormValidator.nameHint(CreateType.CRYPTO, f))
    }
}
