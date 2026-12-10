// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

/** Classifies decoded barcode text. Pure JVM, never throws. */
object ContentParser {

    private val ONE_D_FORMATS: Map<String, String> = mapOf(
        "EAN13" to "EAN_13",
        "EAN8" to "EAN_8",
        "UPCA" to "UPC_A",
        "UPCE" to "UPC_E",
        "CODE128" to "CODE_128",
        "CODE39" to "CODE_39",
        "CODE93" to "CODE_93",
        "ITF" to "ITF",
        "ITF14" to "ITF",
        "CODABAR" to "CODABAR",
        "DATABAR" to "DATA_BAR",
        "DATABAREXPANDED" to "DATA_BAR_EXPANDED",
        "DATABARLIMITED" to "DATA_BAR_LIMITED",
        "RSS14" to "DATA_BAR",
        "RSSEXPANDED" to "DATA_BAR_EXPANDED",
    )

    /** Returns the canonical 1D format name (e.g. `EAN_13`) for [format], or null if it is not a 1D format. */
    fun oneDFormat(format: String?): String? {
        if (format == null) return null
        val key = format.filter { it.isLetterOrDigit() }.uppercase()
        return ONE_D_FORMATS[key]
    }

    private val URL_LIKE = Regex("""^[A-Za-z][A-Za-z0-9+.\-]*://\S*$""")
    private val BLOCKED_PREFIX = Regex("""^(intent|file|content|javascript|data|vbscript):\S""", RegexOption.IGNORE_CASE)

    fun parse(text: String, format: String? = null): ParsedContent {
        val t = text.trim()
        return try {
            parseInternal(t, format)
        } catch (e: Exception) {
            fallback(t)
        } catch (e: StackOverflowError) {
            fallback(t)
        }
    }

    /** Never downgrades secret-bearing payloads to storable plain text. */
    private fun fallback(t: String): ParsedContent = when {
        t.startsWith("otpauth", ignoreCase = true) ->
            Otp(t, OtpKind.UNKNOWN, null, null, null, null, null, null, null)
        t.startsWith("FIDO:/", ignoreCase = true) -> Passkey(t)
        else -> PlainText(t)
    }

    private fun parseInternal(t: String, format: String?): ParsedContent {
        if (t.isEmpty()) return PlainText(t)

        oneDFormat(format)?.let { return Barcode(t, t, it) }

        fun starts(p: String) = t.startsWith(p, ignoreCase = true)

        // Secret-bearing types first.
        if (starts("otpauth:") || starts("otpauth-migration:")) return UriFormats.otp(t)
        if (starts("FIDO:/")) return Passkey(t)

        val typed: ParsedContent? = when {
            starts("WIFI:") -> TextFormats.wifi(t)
            starts("MECARD:") -> TextFormats.mecard(t)
            starts("BEGIN:VCARD") -> TextFormats.vcard(t)
            starts("BEGIN:VEVENT") || (starts("BEGIN:VCALENDAR") && t.contains("BEGIN:VEVENT", ignoreCase = true)) ->
                TextFormats.vevent(t)
            starts("tel:") -> UriFormats.phone(t)
            starts("sms:") || starts("smsto:") -> UriFormats.sms(t)
            starts("mailto:") -> UriFormats.mailto(t)
            starts("MATMSG:") -> UriFormats.matmsg(t)
            starts("geo:") -> UriFormats.geo(t)
            t.startsWith("BCD") -> UriFormats.epc(t)
            else -> {
                val scheme = t.substringBefore(':', "").lowercase()
                if (scheme in UriFormats.CRYPTO_SCHEMES && t.length > scheme.length) UriFormats.crypto(t, scheme) else null
            }
        }
        if (typed != null) return typed

        val oneLine = t.indexOf('\n') < 0 && t.indexOf('\r') < 0
        if (oneLine && (starts("http://") || starts("https://"))) return Url(t)
        if (URL_LIKE.matches(t) || BLOCKED_PREFIX.containsMatchIn(t)) return Url(t)

        if (oneLine && isBareLink(t)) return Url(t)

        return PlainText(t)
    }

    // --- Links written without a scheme ("example.com/x", "www.example.com", "192.168.0.1:8080") ---

    private val BARE_LINK = Regex(
        """^([\p{L}\p{N}](?:[\p{L}\p{N}-]*[\p{L}\p{N}])?(?:\.[\p{L}\p{N}](?:[\p{L}\p{N}-]*[\p{L}\p{N}])?)+)(:\d{1,5})?([/?#]\S*)?$""",
    )
    private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /** TLDs that are far more often file names ("run.sh", "notes.md", "a.zip") than sites; need more evidence. */
    private val FILE_LIKE_TLDS = setOf(
        "zip", "mov", "sh", "py", "md", "rs", "pl", "cc", "pm", "so", "ps", "app", "dev", "bin", "exe", "doc", "ai",
        "js", "ts", "cs", "rb", "kt", "go", "mp", "ml", "tk",
    )

    /**
     * Conservative: a bare domain is only treated as a link when it ends in a real TLD and cannot be an e-mail
     * address or a file name. Anything with `www.`, a path/query, or a port is accepted; a lone `name.tld` is accepted
     * unless the TLD is also a common file extension.
     */
    private fun isBareLink(t: String): Boolean {
        if (t.any { it.isWhitespace() } || '@' in t.substringBefore('/').substringBefore('?').substringBefore('#')) return false
        val m = BARE_LINK.matchEntire(t) ?: return false
        val host = m.groupValues[1].lowercase()
        val hasPort = m.groupValues[2].isNotEmpty()
        val hasPath = m.groupValues[3].length > 1 || (m.groupValues[3] == "/")
        if (IPV4.matches(host)) {
            return (hasPort || hasPath) && host.split('.').all { it.toInt() in 0..255 }
        }
        val labels = host.split('.')
        val tld = labels.last()
        if (!PublicSuffixList.default.isTld(tld)) return false
        if (tld.all { it.isDigit() }) return false
        if (labels.first() == "www" && labels.size >= 3) return true
        if (hasPort || hasPath) return true
        return tld !in FILE_LIKE_TLDS
    }
}
