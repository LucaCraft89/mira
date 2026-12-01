// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.parser.Barcode
import io.github.lucacraft89.mira.core.parser.CalendarEvent
import io.github.lucacraft89.mira.core.parser.Contact
import io.github.lucacraft89.mira.core.parser.ContentParser
import io.github.lucacraft89.mira.core.parser.ContentType
import io.github.lucacraft89.mira.core.parser.Email
import io.github.lucacraft89.mira.core.parser.Geo
import io.github.lucacraft89.mira.core.parser.LinkAnalysis
import io.github.lucacraft89.mira.core.parser.LinkSafety
import io.github.lucacraft89.mira.core.parser.LinkWarning
import io.github.lucacraft89.mira.core.parser.Otp
import io.github.lucacraft89.mira.core.parser.ParsedContent
import io.github.lucacraft89.mira.core.parser.Passkey
import io.github.lucacraft89.mira.core.parser.Payment
import io.github.lucacraft89.mira.core.parser.Phone
import io.github.lucacraft89.mira.core.parser.PlainText
import io.github.lucacraft89.mira.core.parser.Sms
import io.github.lucacraft89.mira.core.parser.SpoofDetector
import io.github.lucacraft89.mira.core.parser.Url
import io.github.lucacraft89.mira.core.parser.Wifi
import io.github.lucacraft89.mira.core.parser.WifiAuth
import io.github.lucacraft89.mira.core.scanner.tracker.DockedCode
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The main dock button (SPEC section 3). */
enum class DockAction {
    OPEN_LINK, CONNECT_WIFI, COPY_PASSWORD, ADD_CONTACT, ADD_TO_CALENDAR, CALL, MESSAGE, EMAIL, OPEN_MAP,
    PAY, ADD_AUTHENTICATOR, COPY,
}

/** Short type label, also used on the AR overlay when there is no domain to show. */
enum class TypeLabel { LINK, WIFI, CONTACT, CALENDAR, PHONE, SMS, EMAIL, GEO, PAYMENT, OTP, PASSKEY, TEXT, BARCODE }

enum class FieldKind {
    PASSWORD, SECURITY, HIDDEN_NETWORK, IBAN, BENEFICIARY, AMOUNT, BIC, REFERENCE, NETWORK,
    PHONE, EMAIL, WHEN, LOCATION, FORMAT, MESSAGE,
}

/** [sensitive] values are masked until the user taps them. */
data class DockField(val kind: FieldKind, val value: String, val sensitive: Boolean = false)

enum class DockNotice { IBAN_INVALID, WIFI_WEP, LINK_BLOCKED, OTP_NEVER_SAVED }

/** Everything the dock needs to render [content], free of Android types so it is unit-testable. */
data class DockUiModel(
    val content: ParsedContent,
    val typeLabel: TypeLabel,
    /** Large text. For links this is the registrable domain. */
    val title: String,
    /** Smaller text under the title. For links the full URL. */
    val subtitle: String?,
    val fields: List<DockField>,
    val warnings: List<LinkWarning>,
    val notices: List<DockNotice>,
    val primary: DockAction,
    val primaryEnabled: Boolean,
    /** Value of the Copy button (Wi-Fi: the password). Empty = nothing to copy. */
    val copyText: String,
    val shareText: String,
    /** The clipboard entry should be flagged sensitive. */
    val sensitive: Boolean,
    /** Long plain text that should collapse. */
    val expandable: Boolean,
    val link: LinkAnalysis?,
) {
    val canCopy: Boolean get() = copyText.isNotEmpty()
    val canShare: Boolean get() = shareText.isNotEmpty()
    val isBlocked: Boolean get() = link?.isBlocked == true
    val raw: String get() = content.raw
}

/** Result of [DockModels.overlayLabel]. */
sealed interface OverlayLabel {
    data class Domain(val text: String, val warn: Boolean) : OverlayLabel
    data class Type(val label: TypeLabel) : OverlayLabel
}

object DockModels {
    const val EXPAND_THRESHOLD_CHARS = 120
    const val EXPAND_THRESHOLD_LINES = 3

    fun primaryAction(content: ParsedContent): DockAction = when (content) {
        is Url -> DockAction.OPEN_LINK
        is Wifi -> if (content.auth == WifiAuth.WEP) DockAction.COPY_PASSWORD else DockAction.CONNECT_WIFI
        is Contact -> DockAction.ADD_CONTACT
        is CalendarEvent -> DockAction.ADD_TO_CALENDAR
        is Phone -> DockAction.CALL
        is Sms -> DockAction.MESSAGE
        is Email -> DockAction.EMAIL
        is Geo -> DockAction.OPEN_MAP
        is Payment -> DockAction.PAY
        is Otp -> DockAction.ADD_AUTHENTICATOR
        is Passkey, is PlainText, is Barcode -> DockAction.COPY
    }

    fun typeLabel(content: ParsedContent): TypeLabel = when (content.type) {
        ContentType.URL -> TypeLabel.LINK
        ContentType.WIFI -> TypeLabel.WIFI
        ContentType.CONTACT -> TypeLabel.CONTACT
        ContentType.CALENDAR -> TypeLabel.CALENDAR
        ContentType.PHONE -> TypeLabel.PHONE
        ContentType.SMS -> TypeLabel.SMS
        ContentType.EMAIL -> TypeLabel.EMAIL
        ContentType.GEO -> TypeLabel.GEO
        ContentType.PAYMENT -> TypeLabel.PAYMENT
        ContentType.OTP -> TypeLabel.OTP
        ContentType.PASSKEY -> TypeLabel.PASSKEY
        ContentType.PLAIN_TEXT -> TypeLabel.TEXT
        ContentType.BARCODE -> TypeLabel.BARCODE
    }

    /** Label drawn next to a code on the AR overlay. Never includes secrets. */
    fun overlayLabel(text: String, format: String?, spoof: SpoofDetector = SpoofDetector.None): OverlayLabel {
        val content = ContentParser.parse(text, format)
        if (content is Url) {
            val link = LinkSafety.analyze(content.url, spoof)
            val domain = link.registrableDomain
            return when {
                link.isBlocked -> OverlayLabel.Domain((link.scheme ?: "?") + ":", warn = true)
                domain != null -> OverlayLabel.Domain(domain, warn = link.hasWarnings)
                else -> OverlayLabel.Type(TypeLabel.LINK)
            }
        }
        return OverlayLabel.Type(typeLabel(content))
    }

    fun build(
        code: DockedCode,
        spoof: SpoofDetector = SpoofDetector.None,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): DockUiModel = build(ContentParser.parse(code.text, code.format), spoof, zone, locale)

    fun build(
        content: ParsedContent,
        spoof: SpoofDetector = SpoofDetector.None,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): DockUiModel {
        var link: LinkAnalysis? = null
        val title: String
        var subtitle: String? = null
        val fields = ArrayList<DockField>()
        val notices = ArrayList<DockNotice>()
        var copyText = content.raw
        var sensitive = false
        var primaryEnabled = true
        var expandable = false

        when (content) {
            is Url -> {
                val a = LinkSafety.analyze(content.url, spoof)
                link = a
                title = if (a.isBlocked) (a.scheme ?: "?") + ":" else a.registrableDomain ?: a.url
                subtitle = a.url.takeIf { it != title }
                if (a.isBlocked) {
                    primaryEnabled = false
                    notices += DockNotice.LINK_BLOCKED
                }
            }
            is Wifi -> {
                title = content.ssid
                content.password?.takeIf { it.isNotEmpty() }?.let {
                    fields += DockField(FieldKind.PASSWORD, it, sensitive = true)
                }
                fields += DockField(FieldKind.SECURITY, content.auth.name)
                if (content.hidden) fields += DockField(FieldKind.HIDDEN_NETWORK, "")
                copyText = content.password?.takeIf { it.isNotEmpty() } ?: content.ssid
                sensitive = !content.password.isNullOrEmpty()
                if (content.auth == WifiAuth.WEP) notices += DockNotice.WIFI_WEP
            }
            is Contact -> {
                title = content.name ?: content.organization ?: content.phones.firstOrNull()
                    ?: content.emails.firstOrNull() ?: content.raw
                subtitle = listOfNotNull(content.title, content.organization.takeIf { content.name != null })
                    .joinToString(" · ").ifEmpty { null }
                content.phones.forEach { fields += DockField(FieldKind.PHONE, it) }
                content.emails.forEach { fields += DockField(FieldKind.EMAIL, it) }
            }
            is CalendarEvent -> {
                title = content.summary?.takeIf { it.isNotBlank() } ?: content.raw
                content.start?.let { s ->
                    val fmt = if (s.allDay) DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                    else DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                    val at = if (s.allDay) s.date.atStartOfDay(ZoneOffset.UTC) else s.toInstant(zone).atZone(zone)
                    fields += DockField(FieldKind.WHEN, fmt.withLocale(locale).format(at))
                }
                content.location?.takeIf { it.isNotBlank() }?.let { fields += DockField(FieldKind.LOCATION, it) }
            }
            is Phone -> title = content.number
            is Sms -> {
                title = content.numbers.joinToString(", ").ifEmpty { content.raw }
                subtitle = content.body?.takeIf { it.isNotBlank() }
            }
            is Email -> {
                title = content.to.joinToString(", ").ifEmpty { content.raw }
                subtitle = content.subject?.takeIf { it.isNotBlank() }
            }
            is Geo -> {
                val coords = if (content.latitude != null && content.longitude != null) {
                    "${content.latitude}, ${content.longitude}"
                } else null
                val q = content.query?.takeIf { it.isNotBlank() }
                title = q ?: coords ?: content.raw
                if (q != null) subtitle = coords
            }
            is Payment.Epc -> {
                title = content.beneficiary?.takeIf { it.isNotBlank() } ?: groupIban(content.iban)
                content.amount?.let { fields += DockField(FieldKind.AMOUNT, "${content.currency} ${it.toPlainString()}") }
                fields += DockField(FieldKind.IBAN, groupIban(content.iban))
                content.bic?.takeIf { it.isNotBlank() }?.let { fields += DockField(FieldKind.BIC, it) }
                (content.reference ?: content.remittance)?.takeIf { it.isNotBlank() }
                    ?.let { fields += DockField(FieldKind.REFERENCE, it) }
                if (!content.ibanValid) notices += DockNotice.IBAN_INVALID
            }
            is Payment.Crypto -> {
                title = content.address
                fields += DockField(FieldKind.NETWORK, content.scheme.replaceFirstChar { it.uppercase() })
                content.amount?.takeIf { it.isNotBlank() }?.let { fields += DockField(FieldKind.AMOUNT, it) }
                content.label?.takeIf { it.isNotBlank() }?.let { fields += DockField(FieldKind.BENEFICIARY, it) }
                content.message?.takeIf { it.isNotBlank() }?.let { fields += DockField(FieldKind.MESSAGE, it) }
            }
            is Otp -> {
                title = content.masked
                sensitive = true
                notices += DockNotice.OTP_NEVER_SAVED
            }
            is Passkey -> {
                title = content.displayText
                copyText = ""
                primaryEnabled = false
                sensitive = true
            }
            is PlainText -> {
                title = content.raw
                expandable = content.raw.length > EXPAND_THRESHOLD_CHARS ||
                    content.raw.count { it == '\n' } + 1 > EXPAND_THRESHOLD_LINES
            }
            is Barcode -> {
                title = content.number
                fields += DockField(FieldKind.FORMAT, content.formatLabel)
                copyText = content.number
            }
        }

        val shareText = when (content) {
            is Passkey -> ""
            is Barcode -> content.number
            else -> content.raw
        }
        return DockUiModel(
            content = content,
            typeLabel = typeLabel(content),
            title = title,
            subtitle = subtitle,
            fields = fields,
            warnings = link?.warnings.orEmpty().filter { it != LinkWarning.BLOCKED_SCHEME }.sortedBy { it.ordinal },
            notices = notices,
            primary = primaryAction(content),
            primaryEnabled = primaryEnabled,
            copyText = copyText,
            shareText = shareText,
            sensitive = sensitive,
            expandable = expandable,
            link = link,
        )
    }

    /** "DE89 3704 0044 0532 0130 00". */
    fun groupIban(iban: String): String = iban.filterNot { it.isWhitespace() }.chunked(4).joinToString(" ")
}
