// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.WifiAuth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormValidatorTest {

    private fun valid(type: CreateType, f: CreateForm): String =
        (FormValidator.payload(type, f) as PayloadResult.Valid).text

    private fun errors(type: CreateType, f: CreateForm): List<FormError> =
        (FormValidator.payload(type, f) as PayloadResult.Invalid).errors

    @Test fun urlGetsSchemeAndIsTrimmed() {
        assertEquals("https://example.com/a", valid(CreateType.URL, CreateForm(url = "  example.com/a ")))
        assertEquals("http://x.org", valid(CreateType.URL, CreateForm(url = "http://x.org")))
    }

    @Test fun urlRequiredAndInvalid() {
        assertEquals(listOf(FormError(FormField.URL, FormErrorKind.REQUIRED)), errors(CreateType.URL, CreateForm(url = "  ")))
        assertEquals(listOf(FormError(FormField.URL, FormErrorKind.INVALID_URL)), errors(CreateType.URL, CreateForm(url = "not a url")))
        assertEquals(listOf(FormError(FormField.URL, FormErrorKind.INVALID_URL)), errors(CreateType.URL, CreateForm(url = "https://")))
    }

    @Test fun textIsVerbatim() {
        assertEquals("  hello\nworld ", valid(CreateType.TEXT, CreateForm(text = "  hello\nworld ")))
        assertEquals(FormErrorKind.REQUIRED, errors(CreateType.TEXT, CreateForm(text = "   "))[0].kind)
    }

    @Test fun wifiWpa() {
        val t = valid(CreateType.WIFI, CreateForm(wifiSsid = "Home;Net", wifiPassword = "pass:word1", wifiAuth = WifiAuth.WPA, wifiHidden = true))
        assertEquals("WIFI:T:WPA;S:Home\\;Net;P:pass\\:word1;H:true;;", t)
    }

    @Test fun wifiOpenNeedsNoPassword() {
        assertEquals("WIFI:T:nopass;S:Cafe;;", valid(CreateType.WIFI, CreateForm(wifiSsid = "Cafe", wifiAuth = WifiAuth.NONE)))
    }

    @Test fun wifiErrors() {
        assertEquals(
            listOf(FormError(FormField.WIFI_SSID, FormErrorKind.REQUIRED), FormError(FormField.WIFI_PASSWORD, FormErrorKind.REQUIRED)),
            errors(CreateType.WIFI, CreateForm()),
        )
        assertEquals(
            listOf(FormError(FormField.WIFI_PASSWORD, FormErrorKind.WPA_PASSWORD_LENGTH)),
            errors(CreateType.WIFI, CreateForm(wifiSsid = "a", wifiPassword = "short")),
        )
        // WEP has no 8..63 rule.
        assertTrue(FormValidator.payload(CreateType.WIFI, CreateForm(wifiSsid = "a", wifiPassword = "12345", wifiAuth = WifiAuth.WEP)) is PayloadResult.Valid)
    }

    @Test fun contact() {
        val t = valid(
            CreateType.CONTACT,
            CreateForm(contactFirstName = "Ada", contactLastName = "Lovelace", contactPhone = "+39 02 1234", contactEmail = "ada@x.org", contactOrganization = "Engines"),
        )
        assertTrue(t.startsWith("BEGIN:VCARD\r\nVERSION:3.0"))
        assertTrue(t.contains("FN:Ada Lovelace"))
        assertTrue(t.contains("TEL;TYPE=CELL:+39 02 1234"))
        assertTrue(t.contains("EMAIL;TYPE=INTERNET:ada@x.org"))
        assertTrue(t.contains("ORG:Engines"))
    }

    @Test fun contactRules() {
        assertEquals(listOf(FormError(FormField.CONTACT_NAME, FormErrorKind.REQUIRED)), errors(CreateType.CONTACT, CreateForm(contactPhone = "123")))
        // organisation alone is a valid "name"
        assertTrue(FormValidator.payload(CreateType.CONTACT, CreateForm(contactOrganization = "ACME")) is PayloadResult.Valid)
        assertEquals(
            listOf(FormError(FormField.CONTACT_PHONE, FormErrorKind.INVALID_PHONE), FormError(FormField.CONTACT_EMAIL, FormErrorKind.INVALID_EMAIL)),
            errors(CreateType.CONTACT, CreateForm(contactFirstName = "A", contactPhone = "abc", contactEmail = "nope")),
        )
    }

    @Test fun email() {
        assertEquals(
            "mailto:a@b.com?subject=Hi%20there&body=Line%201%0ALine%202",
            valid(CreateType.EMAIL, CreateForm(emailTo = " a@b.com ", emailSubject = "Hi there", emailBody = "Line 1\nLine 2")),
        )
        assertEquals("mailto:a@b.com", valid(CreateType.EMAIL, CreateForm(emailTo = "a@b.com")))
        assertEquals(FormErrorKind.INVALID_EMAIL, errors(CreateType.EMAIL, CreateForm(emailTo = "a@b"))[0].kind)
        assertEquals(FormErrorKind.REQUIRED, errors(CreateType.EMAIL, CreateForm())[0].kind)
    }

    @Test fun sms() {
        assertEquals("SMSTO:+39123456:Ciao", valid(CreateType.SMS, CreateForm(smsNumber = "+39 123 456", smsMessage = "Ciao")))
        assertEquals("SMSTO:123", valid(CreateType.SMS, CreateForm(smsNumber = "123")))
        assertEquals(FormErrorKind.INVALID_PHONE, errors(CreateType.SMS, CreateForm(smsNumber = "12"))[0].kind)
    }

    @Test fun phone() {
        assertEquals("tel:+39021234", valid(CreateType.PHONE, CreateForm(phone = "+39 (02) 1234")))
        assertEquals(FormErrorKind.REQUIRED, errors(CreateType.PHONE, CreateForm())[0].kind)
        assertEquals(FormErrorKind.INVALID_PHONE, errors(CreateType.PHONE, CreateForm(phone = "call me"))[0].kind)
    }

    @Test fun emailAndPhoneHelpers() {
        assertTrue(FormValidator.isValidEmail("a.b+c@sub.example.org"))
        assertFalse(FormValidator.isValidEmail("a@b"))
        assertFalse(FormValidator.isValidEmail("a b@c.de"))
        assertTrue(FormValidator.isValidPhone("*123#"))
        assertFalse(FormValidator.isValidPhone("+"))
    }

    @Test fun nameHintNeverLeaksSecrets() {
        val f = CreateForm(wifiSsid = "MyNet", wifiPassword = "supersecret", smsMessage = "private", emailBody = "private")
        assertEquals("MyNet", FormValidator.nameHint(CreateType.WIFI, f))
        assertEquals("", FormValidator.nameHint(CreateType.SMS, f))
        assertEquals("", FormValidator.nameHint(CreateType.EMAIL, f))
        assertEquals("Ada Lovelace", FormValidator.nameHint(CreateType.CONTACT, CreateForm(contactFirstName = "Ada", contactLastName = "Lovelace")))
        assertEquals("ACME", FormValidator.nameHint(CreateType.CONTACT, CreateForm(contactOrganization = "ACME")))
    }

    @Test fun requiredErrorsHiddenUntilAsked() {
        val errs = listOf(FormError(FormField.URL, FormErrorKind.REQUIRED), FormError(FormField.PHONE, FormErrorKind.INVALID_PHONE))
        assertEquals(mapOf(FormField.PHONE to FormErrorKind.INVALID_PHONE), FormErrors.visible(errs, false))
        assertEquals(2, FormErrors.visible(errs, true).size)
    }

    @Test fun detectSharedTextType() {
        assertEquals(CreateType.URL, CreateType.detect("https://example.com/a?b=c"))
        assertEquals(CreateType.URL, CreateType.detect("  HTTP://EXAMPLE.COM \n"))
        assertEquals(CreateType.TEXT, CreateType.detect("look at https://example.com"))
        assertEquals(CreateType.TEXT, CreateType.detect("example.com"))
        assertEquals(CreateType.TEXT, CreateType.detect(""))
    }

    @Test fun sinkRecordUsesQrFormat() {
        var got: Triple<String, String, CreateType>? = null
        val sink = CreatedSink { t, f, ty -> got = Triple(t, f, ty) }
        sink.record("hi", CreateType.TEXT)
        assertEquals(Triple("hi", "QR_CODE", CreateType.TEXT), got)
        CreatedSink.NoOp.record("x", CreateType.URL) // does not throw
    }
}
