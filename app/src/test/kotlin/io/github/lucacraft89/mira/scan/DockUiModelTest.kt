// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.parser.JvmSpoofDetector
import io.github.lucacraft89.mira.core.parser.LinkWarning
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import java.time.ZoneId
import java.util.Locale
import org.junit.Test

class DockUiModelTest {
    private fun model(text: String, format: String = "QRCode") =
        DockModels.build(DockedCode(text, format), JvmSpoofDetector, ZoneId.of("UTC"), Locale.US)

    // ---- URLs ---------------------------------------------------------------------------------------

    @Test fun urlShowsRegistrableDomainLargeAndFullUrlSmall() {
        val m = model("https://www.instagram.com/p/xyz/?utm=1")
        assertEquals("instagram.com", m.title)
        assertEquals("https://www.instagram.com/p/xyz/?utm=1", m.subtitle)
        assertEquals(DockAction.OPEN_LINK, m.primary)
        assertTrue(m.primaryEnabled)
        assertTrue(m.warnings.isEmpty())
        assertEquals(TypeLabel.LINK, m.typeLabel)
        assertTrue(m.canCopy && m.canShare)
    }

    @Test fun insecureHttpWarns() {
        val m = model("http://example.com/")
        assertEquals(listOf(LinkWarning.INSECURE_HTTP), m.warnings)
        assertTrue(m.primaryEnabled)
    }

    @Test fun shortenerAndUserinfoWarnings() {
        assertTrue(LinkWarning.URL_SHORTENER in model("https://bit.ly/abc").warnings)
        val m = model("https://google.com@evil.example/login")
        assertTrue(LinkWarning.USERINFO_TRICK in m.warnings)
        assertEquals("evil.example", m.title)
    }

    @Test fun rawIpWarns() {
        assertTrue(LinkWarning.RAW_IP_HOST in model("http://192.168.0.1/admin").warnings)
    }

    @Test fun punycodeLookalikeWarns() {
        val m = model("https://xn--pple-43d.com/")
        assertTrue(LinkWarning.PUNYCODE_OR_LOOKALIKE in m.warnings)
    }

    @Test fun warningsAreOrderedAndNeverContainBlockedScheme() {
        val m = model("http://bit.ly/x")
        assertEquals(m.warnings.sortedBy { it.ordinal }, m.warnings)
        assertFalse(LinkWarning.BLOCKED_SCHEME in m.warnings)
    }

    @Test fun blockedSchemesDisableOpenAndExplain() {
        for (u in listOf("intent://scan/#Intent;scheme=zxing;end", "file:///sdcard/x", "content://x/y", "javascript:alert(1)")) {
            val m = model(u)
            assertEquals(DockAction.OPEN_LINK, m.primary, u)
            assertFalse(m.primaryEnabled, u)
            assertTrue(m.isBlocked, u)
            assertTrue(DockNotice.LINK_BLOCKED in m.notices, u)
            assertTrue(m.canCopy, u) // text can still be copied
            assertTrue(m.warnings.isEmpty(), u)
        }
    }

    @Test fun nonWebSchemeWarnsButOpens() {
        val m = model("myapp://open/thing")
        assertTrue(LinkWarning.NON_WEB_SCHEME in m.warnings)
        assertTrue(m.primaryEnabled)
    }

    // ---- Wi-Fi --------------------------------------------------------------------------------------

    @Test fun wifiShowsSsidAndMasksPasswordField() {
        val m = model("WIFI:T:WPA;S:Cafe Mira;P:hunter2hunter2;;")
        assertEquals("Cafe Mira", m.title)
        assertEquals(DockAction.CONNECT_WIFI, m.primary)
        val pw = m.fields.single { it.kind == FieldKind.PASSWORD }
        assertTrue(pw.sensitive)
        assertEquals("hunter2hunter2", m.copyText) // Copy copies the password
        assertTrue(m.sensitive)
        assertFalse(m.title.contains("hunter2"))
        assertTrue(m.notices.isEmpty())
    }

    @Test fun wifiWithoutPasswordCopiesSsid() {
        val m = model("WIFI:T:nopass;S:Open Net;;")
        assertEquals("Open Net", m.copyText)
        assertTrue(m.fields.none { it.kind == FieldKind.PASSWORD })
        assertFalse(m.sensitive)
        assertEquals("NONE", m.fields.single { it.kind == FieldKind.SECURITY }.value)
    }

    @Test fun wepFallsBackToCopyPasswordWithNotice() {
        val m = model("WIFI:T:WEP;S:Old;P:abcde;;")
        assertEquals(DockAction.COPY_PASSWORD, m.primary)
        assertTrue(DockNotice.WIFI_WEP in m.notices)
        assertTrue(m.primaryEnabled)
    }

    @Test fun hiddenNetworkIsListed() {
        val m = model("WIFI:T:WPA;S:Ghost;P:password123;H:true;;")
        assertTrue(m.fields.any { it.kind == FieldKind.HIDDEN_NETWORK })
    }

    // ---- other types --------------------------------------------------------------------------------

    @Test fun contactShowsNameAndPhones() {
        val m = model("BEGIN:VCARD\nVERSION:3.0\nFN:Jane Smith\nORG:Acme\nTITLE:CEO\nTEL:555-1\nEMAIL:j@acme.example\nEND:VCARD")
        assertEquals("Jane Smith", m.title)
        assertEquals(DockAction.ADD_CONTACT, m.primary)
        assertEquals(listOf("555-1"), m.fields.filter { it.kind == FieldKind.PHONE }.map { it.value })
        assertEquals(listOf("j@acme.example"), m.fields.filter { it.kind == FieldKind.EMAIL }.map { it.value })
        assertEquals("CEO · Acme", m.subtitle)
    }

    @Test fun calendarShowsSummaryAndFormattedStart() {
        val m = model("BEGIN:VEVENT\nSUMMARY:Standup\nDTSTART:20250601T090000Z\nDTEND:20250601T093000Z\nLOCATION:Room 4\nEND:VEVENT")
        assertEquals("Standup", m.title)
        assertEquals(DockAction.ADD_TO_CALENDAR, m.primary)
        assertTrue(m.fields.single { it.kind == FieldKind.WHEN }.value.contains("2025"))
        assertEquals("Room 4", m.fields.single { it.kind == FieldKind.LOCATION }.value)
    }

    @Test fun phoneSmsEmailGeoActions() {
        assertEquals(DockAction.CALL, model("tel:+391234567").primary)
        assertEquals("+391234567", model("tel:+391234567").title)
        val sms = model("SMSTO:+15551234567:hello")
        assertEquals(DockAction.MESSAGE, sms.primary)
        assertEquals("hello", sms.subtitle)
        val mail = model("mailto:a@b.example?subject=Hi")
        assertEquals(DockAction.EMAIL, mail.primary)
        assertEquals("a@b.example", mail.title)
        assertEquals("Hi", mail.subtitle)
        val geo = model("geo:45.4642,9.19")
        assertEquals(DockAction.OPEN_MAP, geo.primary)
        assertEquals("45.4642, 9.19", geo.title)
    }

    @Test fun epcShowsIbanBeneficiaryAndAmountClearly() {
        val m = model("BCD\n002\n1\nSCT\nBHBLDEHHXXX\nRed Cross of Elbonia\nDE71110220330123456789\nEUR123.45\nCHAR\n\nInvoice 17")
        assertEquals(DockAction.PAY, m.primary)
        assertEquals("Red Cross of Elbonia", m.title)
        assertEquals("EUR 123.45", m.fields.single { it.kind == FieldKind.AMOUNT }.value)
        assertEquals("DE71 1102 2033 0123 4567 89", m.fields.single { it.kind == FieldKind.IBAN }.value)
        assertEquals("BHBLDEHHXXX", m.fields.single { it.kind == FieldKind.BIC }.value)
        assertTrue(m.notices.isEmpty())
        // The amount comes first so it is the most prominent field.
        assertEquals(FieldKind.AMOUNT, m.fields.first().kind)
    }

    @Test fun epcWithBadIbanWarns() {
        val m = model("BCD\n002\n1\nSCT\n\nAcme\nDE00000000000000000000\nEUR1,50")
        assertTrue(DockNotice.IBAN_INVALID in m.notices)
    }

    @Test fun cryptoPaymentShowsAddressAndAmount() {
        val m = model("bitcoin:175tWpb8K1S7NmH4Zx6rewF9WQrcZv245W?amount=0.5&label=Luke")
        assertEquals(DockAction.PAY, m.primary)
        assertEquals("175tWpb8K1S7NmH4Zx6rewF9WQrcZv245W", m.title)
        assertEquals("Bitcoin", m.fields.single { it.kind == FieldKind.NETWORK }.value)
        assertEquals("0.5", m.fields.single { it.kind == FieldKind.AMOUNT }.value)
    }

    @Test fun otpIsMaskedAndFlagged() {
        val m = model("otpauth://totp/Example:alice@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Example")
        assertEquals(DockAction.ADD_AUTHENTICATOR, m.primary)
        assertFalse(m.title.contains("JBSWY3DPEHPK3PXP"))
        assertFalse(m.subtitle.orEmpty().contains("JBSWY3DPEHPK3PXP"))
        assertTrue(m.fields.none { it.value.contains("JBSWY3DPEHPK3PXP") })
        assertTrue(m.sensitive)
        assertTrue(DockNotice.OTP_NEVER_SAVED in m.notices)
        assertFalse(m.content.shouldPersistToHistory)
    }

    @Test fun passkeyHasNothingActionable() {
        val m = model("FIDO:/1234567890")
        assertFalse(m.primaryEnabled)
        assertFalse(m.canCopy)
        assertFalse(m.canShare)
        assertFalse(m.title.contains("1234567890"))
    }

    @Test fun shortPlainTextIsNotExpandable() {
        val m = model("hello world")
        assertEquals(DockAction.COPY, m.primary)
        assertFalse(m.expandable)
        assertEquals("hello world", m.title)
        assertNull(m.subtitle)
    }

    @Test fun longOrMultilinePlainTextIsExpandable() {
        assertTrue(model("x".repeat(DockModels.EXPAND_THRESHOLD_CHARS + 1)).expandable)
        assertTrue(model("a\nb\nc\nd").expandable)
        assertFalse(model("a\nb\nc").expandable)
    }

    @Test fun barcodeShowsNumberAndFormat() {
        val m = model("4006381333931", "EAN13")
        assertEquals(DockAction.COPY, m.primary)
        assertEquals("4006381333931", m.title)
        assertEquals("EAN 13", m.fields.single { it.kind == FieldKind.FORMAT }.value)
        assertEquals("4006381333931", m.copyText)
        assertEquals(TypeLabel.BARCODE, m.typeLabel)
    }

    @Test fun everyParsedTypeHasAPrimaryActionAndLabel() {
        val samples = listOf(
            "https://a.example", "WIFI:T:WPA;S:a;P:12345678;;", "MECARD:N:A;TEL:1;;",
            "BEGIN:VEVENT\nSUMMARY:x\nDTSTART:20250601\nEND:VEVENT", "tel:1", "sms:1", "mailto:a@b.example", "geo:1,2",
            "bitcoin:abc", "otpauth://totp/a?secret=ABC", "FIDO:/1", "plain", "123",
        )
        for (s in samples) {
            val c = ContentParser.parse(s, if (s == "123") "EAN13" else "QRCode")
            val m = DockModels.build(c, JvmSpoofDetector, ZoneId.of("UTC"), Locale.US)
            assertEquals(DockModels.primaryAction(c), m.primary, s)
            assertEquals(DockModels.typeLabel(c), m.typeLabel, s)
        }
    }

    // ---- overlay labels -----------------------------------------------------------------------------

    @Test fun overlayLabelUsesDomainForUrls() {
        assertEquals(OverlayLabel.Domain("example.co.uk", false), DockModels.overlayLabel("https://shop.example.co.uk/x", "QRCode"))
        assertEquals(OverlayLabel.Domain("bit.ly", true), DockModels.overlayLabel("https://bit.ly/x", "QRCode"))
    }

    @Test fun overlayLabelBlockedLinkShowsSchemeWarning() {
        assertEquals(OverlayLabel.Domain("intent:", true), DockModels.overlayLabel("intent://x#Intent;end", "QRCode"))
    }

    @Test fun overlayLabelUsesTypeOtherwiseAndNeverLeaksSecrets() {
        assertEquals(OverlayLabel.Type(TypeLabel.WIFI), DockModels.overlayLabel("WIFI:T:WPA;S:a;P:12345678;;", "QRCode"))
        assertEquals(OverlayLabel.Type(TypeLabel.CONTACT), DockModels.overlayLabel("MECARD:N:A;TEL:1;;", "QRCode"))
        assertEquals(OverlayLabel.Type(TypeLabel.OTP), DockModels.overlayLabel("otpauth://totp/a?secret=ABC", "QRCode"))
        assertEquals(OverlayLabel.Type(TypeLabel.BARCODE), DockModels.overlayLabel("4006381333931", "EAN13"))
        assertEquals(OverlayLabel.Type(TypeLabel.TEXT), DockModels.overlayLabel("just text", "QRCode"))
    }

    @Test fun groupIbanChunksByFour() {
        assertEquals("DE89 3704 0044 0532 0130 00", DockModels.groupIban("DE89370400440532013000"))
        assertEquals("DE89 3704", DockModels.groupIban("DE89 3704"))
    }
}
