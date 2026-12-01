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
}
