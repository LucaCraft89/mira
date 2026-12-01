// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.Contact
import io.github.lucacraft89.mira.core.qrgen.Payloads
import io.github.lucacraft89.mira.core.qrgen.WifiAuth

/** All form fields of every type; only the fields of the selected type are used. */
data class CreateForm(
    val url: String = "",
    val text: String = "",
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val wifiAuth: WifiAuth = WifiAuth.WPA,
    val wifiHidden: Boolean = false,
    val contactFirstName: String = "",
    val contactLastName: String = "",
    val contactPhone: String = "",
    val contactEmail: String = "",
    val contactOrganization: String = "",
    val emailTo: String = "",
    val emailSubject: String = "",
    val emailBody: String = "",
    val smsNumber: String = "",
    val smsMessage: String = "",
    val phone: String = "",
)

enum class FormField {
    URL, TEXT, WIFI_SSID, WIFI_PASSWORD,
    CONTACT_NAME, CONTACT_PHONE, CONTACT_EMAIL,
    EMAIL_TO, SMS_NUMBER, PHONE,
}

enum class FormErrorKind {
    REQUIRED, INVALID_URL, INVALID_EMAIL, INVALID_PHONE, WPA_PASSWORD_LENGTH,
}

data class FormError(val field: FormField, val kind: FormErrorKind)

sealed interface PayloadResult {
    data class Valid(val text: String) : PayloadResult
    data class Invalid(val errors: List<FormError>) : PayloadResult
}

/** Pure form validation and payload building on top of [Payloads]. */
object FormValidator {
    private val EMAIL = Regex("^[^@\\s,;<>]+@[^@\\s,;<>]+\\.[^@\\s,;<>]+$")
    private val PHONE_CHARS = Regex("^[0-9+\\-().*#\\s]+$")
    private val WHITESPACE = Regex("\\s")
    private val SCHEME_ONLY = Regex("^[A-Za-z][A-Za-z0-9+.-]*:(//)?$")

    fun isValidEmail(s: String) = EMAIL.matches(s.trim())

    fun isValidPhone(s: String): Boolean {
        val t = s.trim()
        return PHONE_CHARS.matches(t) && t.count { it.isDigit() } >= 3
    }

    fun isValidUrl(s: String): Boolean {
        val t = s.trim()
        return t.isNotEmpty() && !WHITESPACE.containsMatchIn(t) && !SCHEME_ONLY.matches(t)
    }

    fun payload(type: CreateType, f: CreateForm): PayloadResult {
        val errors = ArrayList<FormError>()
        fun err(field: FormField, kind: FormErrorKind) { errors += FormError(field, kind) }

        val text: String = when (type) {
            CreateType.URL -> {
                when {
                    f.url.isBlank() -> err(FormField.URL, FormErrorKind.REQUIRED)
                    !isValidUrl(f.url) -> err(FormField.URL, FormErrorKind.INVALID_URL)
                }
                Payloads.url(f.url)
            }
            CreateType.TEXT -> {
                if (f.text.isBlank()) err(FormField.TEXT, FormErrorKind.REQUIRED)
                Payloads.text(f.text)
            }
            CreateType.WIFI -> {
                if (f.wifiSsid.isEmpty()) err(FormField.WIFI_SSID, FormErrorKind.REQUIRED)
                if (f.wifiAuth != WifiAuth.NONE) {
                    if (f.wifiPassword.isEmpty()) err(FormField.WIFI_PASSWORD, FormErrorKind.REQUIRED)
                    else if (f.wifiAuth == WifiAuth.WPA && f.wifiPassword.length !in 8..63) {
                        err(FormField.WIFI_PASSWORD, FormErrorKind.WPA_PASSWORD_LENGTH)
                    }
                }
                Payloads.wifi(f.wifiSsid, f.wifiPassword, f.wifiAuth, f.wifiHidden)
            }
            CreateType.CONTACT -> {
                if (f.contactFirstName.isBlank() && f.contactLastName.isBlank() && f.contactOrganization.isBlank()) {
                    err(FormField.CONTACT_NAME, FormErrorKind.REQUIRED)
                }
                if (f.contactPhone.isNotBlank() && !isValidPhone(f.contactPhone)) {
                    err(FormField.CONTACT_PHONE, FormErrorKind.INVALID_PHONE)
                }
                if (f.contactEmail.isNotBlank() && !isValidEmail(f.contactEmail)) {
                    err(FormField.CONTACT_EMAIL, FormErrorKind.INVALID_EMAIL)
                }
                Payloads.vCard(
                    Contact(
                        firstName = f.contactFirstName.trim(),
                        lastName = f.contactLastName.trim(),
                        organization = f.contactOrganization.trim(),
                        phone = f.contactPhone.trim(),
                        email = f.contactEmail.trim(),
                    ),
                )
            }
            CreateType.EMAIL -> {
                when {
                    f.emailTo.isBlank() -> err(FormField.EMAIL_TO, FormErrorKind.REQUIRED)
                    !isValidEmail(f.emailTo) -> err(FormField.EMAIL_TO, FormErrorKind.INVALID_EMAIL)
                }
                Payloads.mailto(f.emailTo, f.emailSubject, f.emailBody)
            }
            CreateType.SMS -> {
                when {
                    f.smsNumber.isBlank() -> err(FormField.SMS_NUMBER, FormErrorKind.REQUIRED)
                    !isValidPhone(f.smsNumber) -> err(FormField.SMS_NUMBER, FormErrorKind.INVALID_PHONE)
                }
                Payloads.sms(f.smsNumber, f.smsMessage)
            }
            CreateType.PHONE -> {
                when {
                    f.phone.isBlank() -> err(FormField.PHONE, FormErrorKind.REQUIRED)
                    !isValidPhone(f.phone) -> err(FormField.PHONE, FormErrorKind.INVALID_PHONE)
                }
                Payloads.tel(f.phone)
            }
        }
        return if (errors.isEmpty()) PayloadResult.Valid(text) else PayloadResult.Invalid(errors)
    }

    /**
     * Short, non-sensitive text used in export file names. Never the Wi-Fi password or a
     * message body.
     */
    fun nameHint(type: CreateType, f: CreateForm): String = when (type) {
        CreateType.URL -> f.url
        CreateType.TEXT -> f.text
        CreateType.WIFI -> f.wifiSsid
        CreateType.CONTACT -> listOf(f.contactFirstName, f.contactLastName).filter { it.isNotBlank() }
            .joinToString(" ").ifBlank { f.contactOrganization }
        CreateType.EMAIL -> f.emailTo
        CreateType.SMS -> f.smsNumber
        CreateType.PHONE -> f.phone
    }
}
