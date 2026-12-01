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

        return PlainText(t)
    }
}
