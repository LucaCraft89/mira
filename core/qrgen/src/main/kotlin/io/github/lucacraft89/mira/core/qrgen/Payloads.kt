// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

/** Wi-Fi authentication type as written in the `T:` field. WPA covers WPA2/WPA3 personal. */
enum class WifiAuth(val token: String) { WPA("WPA"), WEP("WEP"), NONE("nopass") }

/** Contact data for a vCard 3.0 payload. Blank fields are omitted. */
data class Contact(
    val firstName: String = "",
    val lastName: String = "",
    val organization: String = "",
    val title: String = "",
    val phone: String = "",
    val email: String = "",
    val url: String = "",
    val street: String = "",
    val city: String = "",
    val region: String = "",
    val postalCode: String = "",
    val country: String = "",
    val note: String = "",
)

/** Calendar event for a `VEVENT` payload. A null [startTime] means an all-day event ([endDate] is then inclusive). */
data class EventData(
    val summary: String,
    val startDate: java.time.LocalDate,
    val startTime: java.time.LocalTime? = null,
    val endDate: java.time.LocalDate = startDate,
    val endTime: java.time.LocalTime? = null,
    val location: String = "",
    val description: String = "",
)

/** Coins the creator can build a payment URI for. Only [supportsAmount] coins use the BIP21 `amount` unit (whole coins). */
enum class CryptoCoin(val scheme: String, val supportsAmount: Boolean) {
    BITCOIN("bitcoin", true),
    LITECOIN("litecoin", true),
    BITCOIN_CASH("bitcoincash", true),
    DOGECOIN("dogecoin", true),

    /** ERC-681 `value` is in wei, so Mira offers the address only and lets the payer type the amount. */
    ETHEREUM("ethereum", false),
}

/** Pure string builders for the supported QR content types. */
object Payloads {

    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val KNOWN_NO_SLASH = Regex("^(mailto|tel|sms|smsto|geo|urn|market|bitcoin):", RegexOption.IGNORE_CASE)

    /** Trims the input and prepends `https://` when it carries no scheme. */
    fun url(input: String): String {
        val t = input.trim()
        return if (SCHEME.containsMatchIn(t) || KNOWN_NO_SLASH.containsMatchIn(t)) t else "https://$t"
    }

    fun text(input: String): String = input

    /** Escapes `\ ; , : "` with a backslash, as required by the WIFI: format. */
    fun escapeWifi(value: String): String {
        val sb = StringBuilder(value.length + 4)
        for (c in value) {
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }

    fun wifi(ssid: String, password: String, auth: WifiAuth, hidden: Boolean = false): String {
        val sb = StringBuilder("WIFI:T:").append(auth.token).append(";S:").append(escapeWifi(ssid)).append(';')
        if (auth != WifiAuth.NONE) sb.append("P:").append(escapeWifi(password)).append(';')
        if (hidden) sb.append("H:true;")
        sb.append(';')
        return sb.toString()
    }

    /** vCard text-value escaping: backslash, semicolon, comma and newlines. */
    fun escapeVCard(value: String): String {
        val sb = StringBuilder(value.length + 4)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                ';' -> sb.append("\\;")
                ',' -> sb.append("\\,")
                '\n' -> sb.append("\\n")
                '\r' -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** vCard 3.0, CRLF line endings. */
    fun vCard(c: Contact): String {
        val lines = ArrayList<String>()
        lines += "BEGIN:VCARD"
        lines += "VERSION:3.0"
        val fn = listOf(c.firstName, c.lastName).filter { it.isNotBlank() }.joinToString(" ")
        lines += "N:${escapeVCard(c.lastName)};${escapeVCard(c.firstName)};;;"
        lines += "FN:${escapeVCard(fn.ifBlank { c.organization })}"
        if (c.organization.isNotBlank()) lines += "ORG:${escapeVCard(c.organization)}"
        if (c.title.isNotBlank()) lines += "TITLE:${escapeVCard(c.title)}"
        if (c.phone.isNotBlank()) lines += "TEL;TYPE=CELL:${escapeVCard(c.phone)}"
        if (c.email.isNotBlank()) lines += "EMAIL;TYPE=INTERNET:${escapeVCard(c.email)}"
        if (c.url.isNotBlank()) lines += "URL:${escapeVCard(c.url)}"
        if (listOf(c.street, c.city, c.region, c.postalCode, c.country).any { it.isNotBlank() }) {
            lines += "ADR;TYPE=HOME:;;${escapeVCard(c.street)};${escapeVCard(c.city)};" +
                "${escapeVCard(c.region)};${escapeVCard(c.postalCode)};${escapeVCard(c.country)}"
        }
        if (c.note.isNotBlank()) lines += "NOTE:${escapeVCard(c.note)}"
        lines += "END:VCARD"
        return lines.joinToString("\r\n")
    }

    /** RFC 3986 percent-encoding of UTF-8 bytes; [extraSafe] chars are left as-is. */
    fun percentEncode(value: String, extraSafe: String = ""): String {
        val sb = StringBuilder()
        for (b in value.toByteArray(Charsets.UTF_8)) {
            val v = b.toInt() and 0xFF
            val ch = v.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-._~" || (v < 128 && ch in extraSafe)) {
                sb.append(ch)
            } else {
                sb.append('%').append("0123456789ABCDEF"[v shr 4]).append("0123456789ABCDEF"[v and 0xF])
            }
        }
        return sb.toString()
    }

    fun mailto(address: String, subject: String = "", body: String = ""): String {
        val sb = StringBuilder("mailto:").append(percentEncode(address.trim(), "@,+"))
        val params = ArrayList<String>()
        if (subject.isNotEmpty()) params += "subject=" + percentEncode(subject)
        if (body.isNotEmpty()) params += "body=" + percentEncode(body)
        if (params.isNotEmpty()) sb.append('?').append(params.joinToString("&"))
        return sb.toString()
    }

    /** `SMSTO:number:message` (the message is not escaped; this is the de-facto format). */
    fun sms(number: String, message: String = ""): String {
        val n = number.filter { !it.isWhitespace() }
        return if (message.isEmpty()) "SMSTO:$n" else "SMSTO:$n:$message"
    }

    fun tel(number: String): String = "tel:" + number.filter { it in '0'..'9' || it == '+' || it == '*' || it == '#' }

    // ---- location, event, payments -----------------------------------------------------------

    /** Decimal degrees with at most 6 places (about 10 cm) and no trailing zeros, always with a dot. */
    fun coordinate(value: Double): String {
        val s = java.math.BigDecimal(value).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return if (s == "-0") "0" else s
    }

    /**
     * `geo:lat,lon`. A [label] uses the common `geo:0,0?q=lat,lon(label)` form, which map apps show as a named pin.
     */
    fun geo(latitude: Double, longitude: Double, label: String = ""): String {
        val lat = coordinate(latitude)
        val lon = coordinate(longitude)
        val l = label.trim()
        return if (l.isEmpty()) "geo:$lat,$lon" else "geo:0,0?q=$lat,$lon(${percentEncode(l)})"
    }

    /** iCalendar text-value escaping: backslash, semicolon, comma and newlines. */
    fun escapeIcs(value: String): String = escapeVCard(value)

    /**
     * A `VCALENDAR` with one `VEVENT`, CRLF line endings. Timed events are written as floating local time (no zone), so
     * the scanning phone shows the same wall-clock time that was typed. All-day events use `VALUE=DATE` with the
     * exclusive end date iCalendar requires.
     */
    fun event(e: EventData, stamp: java.time.Instant = java.time.Instant.now(), uid: String = java.util.UUID.randomUUID().toString()): String {
        val date = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
        val dt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", java.util.Locale.ROOT)
        val lines = ArrayList<String>()
        lines += "BEGIN:VCALENDAR"
        lines += "VERSION:2.0"
        lines += "PRODID:-//Mira//QR//EN"
        lines += "BEGIN:VEVENT"
        lines += "UID:$uid"
        lines += "DTSTAMP:" + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", java.util.Locale.ROOT)
            .format(stamp.atOffset(java.time.ZoneOffset.UTC))
        if (e.startTime == null) {
            val lastDay = if (e.endDate.isBefore(e.startDate)) e.startDate else e.endDate
            lines += "DTSTART;VALUE=DATE:" + date.format(e.startDate)
            lines += "DTEND;VALUE=DATE:" + date.format(lastDay.plusDays(1))
        } else {
            val start = e.startDate.atTime(e.startTime)
            lines += "DTSTART:" + dt.format(start)
            val end = e.endTime?.let { e.endDate.atTime(it) }
            if (end != null && end.isAfter(start)) lines += "DTEND:" + dt.format(end)
        }
        lines += "SUMMARY:${escapeIcs(e.summary.trim())}"
        if (e.location.isNotBlank()) lines += "LOCATION:${escapeIcs(e.location.trim())}"
        if (e.description.isNotBlank()) lines += "DESCRIPTION:${escapeIcs(e.description.trim())}"
        lines += "END:VEVENT"
        lines += "END:VCALENDAR"
        return lines.joinToString("\r\n")
    }

    /** ISO 13616 check: the IBAN with its first four characters moved to the end must be 1 modulo 97. */
    fun ibanValid(iban: String): Boolean {
        val s = iban.filter { !it.isWhitespace() }.uppercase()
        if (s.length !in 15..34 || !s.all { it in 'A'..'Z' || it in '0'..'9' }) return false
        if (!(s[0] in 'A'..'Z' && s[1] in 'A'..'Z' && s[2] in '0'..'9' && s[3] in '0'..'9')) return false
        var rem = 0
        for (c in s.substring(4) + s.substring(0, 4)) {
            val v = if (c in '0'..'9') c - '0' else c - 'A' + 10
            rem = if (v < 10) (rem * 10 + v) % 97 else (rem * 100 + v) % 97
        }
        return rem == 1
    }

    /**
     * EPC / "GiroCode" SEPA credit transfer (version 002, UTF-8). [amountCents] is optional; the payer's banking app
     * then asks for it. Only the unstructured [remittance] text is supported (it excludes a structured reference).
     */
    fun epc(name: String, iban: String, amountCents: Long? = null, remittance: String = "", bic: String = ""): String {
        val lines = listOf(
            "BCD", "002", "1", "SCT",
            bic.filter { !it.isWhitespace() }.uppercase(),
            name.trim().take(70),
            iban.filter { !it.isWhitespace() }.uppercase(),
            amountCents?.let { "EUR%d.%02d".format(java.util.Locale.ROOT, it / 100, it % 100) }.orEmpty(),
            "", "",
            remittance.trim().replace(Regex("\\s+"), " ").take(140),
        )
        return lines.dropLastWhile { it.isEmpty() }.joinToString("\n")
    }

    /** BIP21-style `scheme:address?amount=..&label=..&message=..`. [amount] is a decimal string in whole coins. */
    fun crypto(coin: CryptoCoin, address: String, amount: String = "", label: String = "", message: String = ""): String {
        val sb = StringBuilder(coin.scheme).append(':').append(address.trim())
        val params = ArrayList<String>()
        if (coin.supportsAmount && amount.isNotBlank()) params += "amount=" + amount.trim()
        if (label.isNotBlank()) params += "label=" + percentEncode(label.trim())
        if (message.isNotBlank()) params += "message=" + percentEncode(message.trim())
        if (params.isNotEmpty()) sb.append('?').append(params.joinToString("&"))
        return sb.toString()
    }
}
