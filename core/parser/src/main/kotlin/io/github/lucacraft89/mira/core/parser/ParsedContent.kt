// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

enum class ContentType {
    URL, WIFI, CONTACT, CALENDAR, PHONE, SMS, EMAIL, GEO, PAYMENT, OTP, PASSKEY, PLAIN_TEXT, BARCODE,
}

/** Result of [ContentParser.parse]. */
sealed class ParsedContent {
    abstract val type: ContentType

    /** The original (trimmed) payload. For [Otp] and [Passkey] this contains secrets; never log or persist it. */
    abstract val raw: String

    /** False for content that must never reach history ([Otp], [Passkey]). */
    open val shouldPersistToHistory: Boolean get() = true

    /** Text that is safe to show in the UI. */
    open val displayText: String get() = raw

    /** Copy that is safe to store in history (Wi-Fi password masked). */
    open fun redactedForStorage(): ParsedContent = this
}

data class Url(override val raw: String) : ParsedContent() {
    override val type get() = ContentType.URL
    val url: String get() = raw
}

enum class WifiAuth { NONE, WEP, WPA, WPA2, WPA3 }

data class Wifi(
    override val raw: String,
    val ssid: String,
    val password: String?,
    val auth: WifiAuth,
    val hidden: Boolean,
    /** The unmodified `T:` value, if any. */
    val authRaw: String? = null,
) : ParsedContent() {
    override val type get() = ContentType.WIFI

    override val displayText: String get() = ssid

    override fun redactedForStorage(): Wifi {
        if (password.isNullOrEmpty()) return this
        val masked = copy(password = MASK)
        return masked.copy(raw = masked.toRawString())
    }

    /** Re-encodes this network as a `WIFI:` payload (with escaping). */
    fun toRawString(): String {
        val t = authRaw ?: if (auth == WifiAuth.NONE) "nopass" else auth.name
        return buildString {
            append("WIFI:T:").append(escapeWifi(t)).append(";S:").append(escapeWifi(ssid)).append(';')
            if (!password.isNullOrEmpty()) append("P:").append(escapeWifi(password)).append(';')
            if (hidden) append("H:true;")
            append(';')
        }
    }

    // Keep the password out of logs.
    override fun toString() =
        "Wifi(ssid=$ssid, auth=$auth, hidden=$hidden, password=${if (password == null) "null" else "***"})"

    companion object {
        const val MASK = "••••"

        private fun escapeWifi(s: String) = buildString {
            for (c in s) {
                if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') append('\\')
                append(c)
            }
        }
    }
}

data class Contact(
    override val raw: String,
    val name: String?,
    val organization: String?,
    val title: String?,
    val phones: List<String>,
    val emails: List<String>,
    val addresses: List<String>,
    val urls: List<String>,
    val note: String?,
) : ParsedContent() {
    override val type get() = ContentType.CONTACT
}

/** A calendar date or date-time. [time] == null means an all-day date. */
data class EventDateTime(
    val date: LocalDate,
    val time: LocalTime?,
    val utc: Boolean,
    val tzid: String?,
) {
    val allDay: Boolean get() = time == null

    /** Floating and unknown-TZID times are interpreted in [defaultZone]; all-day dates map to local midnight. */
    fun toInstant(defaultZone: ZoneId): Instant {
        val zone: ZoneId = when {
            utc -> ZoneOffset.UTC
            tzid != null -> runCatching { ZoneId.of(tzid) }.getOrDefault(defaultZone)
            else -> defaultZone
        }
        return date.atTime(time ?: LocalTime.MIDNIGHT).atZone(zone).toInstant()
    }
}

data class CalendarEvent(
    override val raw: String,
    val summary: String?,
    val start: EventDateTime?,
    /** For all-day events iCalendar DTEND is exclusive (the day after the last day). Kept as in the payload. */
    val end: EventDateTime?,
    val location: String?,
    val description: String?,
) : ParsedContent() {
    override val type get() = ContentType.CALENDAR
}

data class Phone(override val raw: String, val number: String) : ParsedContent() {
    override val type get() = ContentType.PHONE
}

data class Sms(override val raw: String, val numbers: List<String>, val body: String?) : ParsedContent() {
    override val type get() = ContentType.SMS
    val number: String? get() = numbers.firstOrNull()
}

data class Email(
    override val raw: String,
    val to: List<String>,
    val cc: List<String>,
    val bcc: List<String>,
    val subject: String?,
    val body: String?,
) : ParsedContent() {
    override val type get() = ContentType.EMAIL
}

data class Geo(
    override val raw: String,
    val latitude: Double?,
    val longitude: Double?,
    val altitude: Double?,
    /** `q=` search text or point label. */
    val query: String?,
) : ParsedContent() {
    override val type get() = ContentType.GEO
}

sealed class Payment : ParsedContent() {
    final override val type get() = ContentType.PAYMENT

    /** EPC / SEPA credit transfer QR ("GiroCode"). */
    data class Epc(
        override val raw: String,
        /** "001" or "002". */
        val version: String?,
        val beneficiary: String?,
        val iban: String,
        /** True when the IBAN passes the ISO 13616 mod-97 check. */
        val ibanValid: Boolean,
        val bic: String?,
        val amount: BigDecimal?,
        val currency: String,
        val purpose: String?,
        /** Structured remittance (creditor reference). */
        val reference: String?,
        /** Unstructured remittance text. */
        val remittance: String?,
        val information: String?,
    ) : Payment()

    /** BIP21-style URI: bitcoin:, ethereum:, litecoin:, ... */
    data class Crypto(
        override val raw: String,
        val scheme: String,
        val address: String,
        /** As written in the payload (unit depends on the scheme, e.g. BTC or wei). */
        val amount: String?,
        val label: String?,
        val message: String?,
        val params: Map<String, String>,
    ) : Payment()
}

enum class OtpKind { TOTP, HOTP, MIGRATION, UNKNOWN }

data class Otp(
    override val raw: String,
    val kind: OtpKind,
    val issuer: String?,
    val account: String?,
    val secret: String?,
    val algorithm: String?,
    val digits: Int?,
    val period: Int?,
    val counter: Long?,
) : ParsedContent() {
    override val type get() = ContentType.OTP
    override val shouldPersistToHistory get() = false

    /** Display string without the secret. */
    val masked: String
        get() {
            if (kind == OtpKind.MIGRATION) return "Authenticator export $SECRET_MASK"
            val iss = issuer?.takeIf { it.isNotBlank() }
            val acc = account?.takeIf { it.isNotBlank() }
            val who = when {
                iss != null && acc != null -> "$iss ($acc)"
                iss != null -> iss
                acc != null -> acc
                else -> "2FA code"
            }
            return "$who $SECRET_MASK"
        }

    override val displayText: String get() = masked

    override fun toString() = "Otp(kind=$kind, issuer=$issuer, account=$account, secret=***)"

    companion object {
        const val SECRET_MASK = "••••••"
    }
}

data class Passkey(override val raw: String) : ParsedContent() {
    override val type get() = ContentType.PASSKEY
    override val shouldPersistToHistory get() = false
    override val displayText: String get() = "Passkey sign-in"
    override fun toString() = "Passkey(***)"
}

data class PlainText(override val raw: String) : ParsedContent() {
    override val type get() = ContentType.PLAIN_TEXT
}

data class Barcode(override val raw: String, val number: String, val format: String) : ParsedContent() {
    override val type get() = ContentType.BARCODE

    /** Human-readable format label, e.g. "EAN 13". */
    val formatLabel: String get() = format.replace('_', ' ')
}
