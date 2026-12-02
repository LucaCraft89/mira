// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.Contact
import io.github.lucacraft89.mira.core.qrgen.CryptoCoin
import io.github.lucacraft89.mira.core.qrgen.EventData
import io.github.lucacraft89.mira.core.qrgen.Payloads
import io.github.lucacraft89.mira.core.qrgen.WifiAuth
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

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
    val geoLatitude: String = "",
    val geoLongitude: String = "",
    val geoLabel: String = "",
    val eventTitle: String = "",
    val eventAllDay: Boolean = false,
    val eventStartDate: LocalDate? = null,
    val eventStartTime: LocalTime? = null,
    val eventEndDate: LocalDate? = null,
    val eventEndTime: LocalTime? = null,
    val eventLocation: String = "",
    val eventDescription: String = "",
    val sepaName: String = "",
    val sepaIban: String = "",
    val sepaAmount: String = "",
    val sepaRemittance: String = "",
    val sepaBic: String = "",
    val cryptoCoin: CryptoCoin = CryptoCoin.BITCOIN,
    val cryptoAddress: String = "",
    val cryptoAmount: String = "",
    val cryptoLabel: String = "",
    val cryptoMessage: String = "",
)

enum class FormField {
    URL, TEXT, WIFI_SSID, WIFI_PASSWORD,
    CONTACT_NAME, CONTACT_PHONE, CONTACT_EMAIL,
    EMAIL_TO, SMS_NUMBER, PHONE,
    GEO_LATITUDE, GEO_LONGITUDE,
    EVENT_TITLE, EVENT_START, EVENT_END,
    SEPA_NAME, SEPA_IBAN, SEPA_AMOUNT, SEPA_BIC,
    CRYPTO_ADDRESS, CRYPTO_AMOUNT,
}

enum class FormErrorKind {
    REQUIRED, INVALID_URL, INVALID_EMAIL, INVALID_PHONE, WPA_PASSWORD_LENGTH,
    INVALID_LATITUDE, INVALID_LONGITUDE, END_BEFORE_START,
    INVALID_IBAN, INVALID_BIC, INVALID_AMOUNT, INVALID_ADDRESS,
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

    private val BIC = Regex("^[A-Za-z]{6}[A-Za-z0-9]{2}([A-Za-z0-9]{3})?$")
    private val ETH_ADDRESS = Regex("^0x[0-9a-fA-F]{40}$")
    private val CRYPTO_ADDRESS = Regex("^[A-Za-z0-9]{14,120}$")
    private val COIN_AMOUNT = Regex("^\\d{1,12}(\\.\\d{1,8})?$")
    private val EUR_AMOUNT = Regex("^\\d{1,9}(\\.\\d{1,2})?$")

    /** Decimal number typed by a person: a comma is accepted as the decimal separator. */
    fun parseDecimal(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    /** SEPA amount in cents; null when blank (the payer then types it) or not a valid 0.01 to 999 999 999.99 amount. */
    fun sepaCents(s: String): Long? {
        val t = s.trim().replace(',', '.')
        if (!EUR_AMOUNT.matches(t)) return null
        val cents = BigDecimal(t).movePointRight(2).toLong()
        return cents.takeIf { it >= 1 }
    }

    fun isValidCryptoAddress(coin: CryptoCoin, s: String): Boolean {
        val t = s.trim()
        return if (coin == CryptoCoin.ETHEREUM) ETH_ADDRESS.matches(t)
        else CRYPTO_ADDRESS.matches(t.removePrefix(coin.scheme + ":"))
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
            CreateType.LOCATION -> {
                val lat = parseDecimal(f.geoLatitude)
                val lon = parseDecimal(f.geoLongitude)
                when {
                    f.geoLatitude.isBlank() -> err(FormField.GEO_LATITUDE, FormErrorKind.REQUIRED)
                    lat == null || lat !in -90.0..90.0 -> err(FormField.GEO_LATITUDE, FormErrorKind.INVALID_LATITUDE)
                }
                when {
                    f.geoLongitude.isBlank() -> err(FormField.GEO_LONGITUDE, FormErrorKind.REQUIRED)
                    lon == null || lon !in -180.0..180.0 -> err(FormField.GEO_LONGITUDE, FormErrorKind.INVALID_LONGITUDE)
                }
                if (lat != null && lon != null && errors.isEmpty()) Payloads.geo(lat, lon, f.geoLabel) else ""
            }
            CreateType.EVENT -> {
                if (f.eventTitle.isBlank()) err(FormField.EVENT_TITLE, FormErrorKind.REQUIRED)
                val startDate = f.eventStartDate
                if (startDate == null) err(FormField.EVENT_START, FormErrorKind.REQUIRED)
                else if (!f.eventAllDay && f.eventStartTime == null) err(FormField.EVENT_START, FormErrorKind.REQUIRED)
                val endDate = f.eventEndDate ?: startDate
                if (startDate != null && endDate != null) {
                    val endsBefore = when {
                        endDate.isBefore(startDate) -> true
                        f.eventAllDay -> false
                        endDate == startDate -> f.eventStartTime != null && f.eventEndTime != null && !f.eventEndTime.isAfter(f.eventStartTime)
                        else -> false
                    }
                    if (endsBefore) err(FormField.EVENT_END, FormErrorKind.END_BEFORE_START)
                }
                if (errors.isEmpty() && startDate != null) {
                    Payloads.event(
                        EventData(
                            summary = f.eventTitle,
                            startDate = startDate,
                            startTime = if (f.eventAllDay) null else f.eventStartTime,
                            endDate = endDate ?: startDate,
                            endTime = if (f.eventAllDay) null else f.eventEndTime,
                            location = f.eventLocation,
                            description = f.eventDescription,
                        ),
                    )
                } else ""
            }
            CreateType.SEPA -> {
                if (f.sepaName.isBlank()) err(FormField.SEPA_NAME, FormErrorKind.REQUIRED)
                when {
                    f.sepaIban.isBlank() -> err(FormField.SEPA_IBAN, FormErrorKind.REQUIRED)
                    !Payloads.ibanValid(f.sepaIban) -> err(FormField.SEPA_IBAN, FormErrorKind.INVALID_IBAN)
                }
                if (f.sepaAmount.isNotBlank() && sepaCents(f.sepaAmount) == null) err(FormField.SEPA_AMOUNT, FormErrorKind.INVALID_AMOUNT)
                if (f.sepaBic.isNotBlank() && !BIC.matches(f.sepaBic.trim())) err(FormField.SEPA_BIC, FormErrorKind.INVALID_BIC)
                Payloads.epc(
                    f.sepaName, f.sepaIban,
                    f.sepaAmount.takeIf { it.isNotBlank() }?.let { sepaCents(it) },
                    f.sepaRemittance, f.sepaBic,
                )
            }
            CreateType.CRYPTO -> {
                when {
                    f.cryptoAddress.isBlank() -> err(FormField.CRYPTO_ADDRESS, FormErrorKind.REQUIRED)
                    !isValidCryptoAddress(f.cryptoCoin, f.cryptoAddress) -> err(FormField.CRYPTO_ADDRESS, FormErrorKind.INVALID_ADDRESS)
                }
                val amount = f.cryptoAmount.trim().replace(',', '.')
                if (f.cryptoCoin.supportsAmount && amount.isNotEmpty() &&
                    (!COIN_AMOUNT.matches(amount) || BigDecimal(amount).signum() <= 0)
                ) err(FormField.CRYPTO_AMOUNT, FormErrorKind.INVALID_AMOUNT)
                Payloads.crypto(
                    f.cryptoCoin, f.cryptoAddress.trim().removePrefix(f.cryptoCoin.scheme + ":"),
                    amount, f.cryptoLabel, f.cryptoMessage,
                )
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
        CreateType.LOCATION -> f.geoLabel
        CreateType.EVENT -> f.eventTitle
        // Never the IBAN or a wallet address: file names get shared.
        CreateType.SEPA -> f.sepaName
        CreateType.CRYPTO -> f.cryptoCoin.scheme
    }
}
