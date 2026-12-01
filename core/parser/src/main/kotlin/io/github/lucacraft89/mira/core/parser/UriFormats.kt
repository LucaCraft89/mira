// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import java.math.BigDecimal
import java.math.BigInteger

/** tel:, sms:, mailto:, MATMSG:, geo:, EPC, crypto URIs, otpauth:. All return null when unusable. */
internal object UriFormats {

    fun phone(text: String): Phone? {
        val rest = text.substring(4).removePrefix("//")
        val number = percentDecode(rest).trim()
        return if (number.isEmpty()) null else Phone(text, number)
    }

    private fun splitNumbers(s: String): List<String> =
        s.split(',', ';').map { percentDecode(it).trim() }.filter { it.isNotEmpty() }

    fun sms(text: String): Sms? {
        val isSmsTo = text.startsWith("smsto:", ignoreCase = true)
        val rest = text.substring(if (isSmsTo) 6 else 4)
        val numbers: List<String>
        var body: String? = null
        val q = rest.indexOf('?')
        val amp = rest.indexOf("&body=", ignoreCase = true)
        val colon = rest.indexOf(':')
        when {
            isSmsTo && colon >= 0 && (q < 0 || colon < q) -> {
                numbers = splitNumbers(rest.substring(0, colon))
                body = rest.substring(colon + 1)
            }
            q >= 0 -> {
                numbers = splitNumbers(rest.substring(0, q))
                body = parseQuery(rest.substring(q + 1), false).firstValue("body")
            }
            amp >= 0 -> {
                numbers = splitNumbers(rest.substring(0, amp))
                body = percentDecode(rest.substring(amp + 6).substringBefore('&'))
            }
            else -> numbers = splitNumbers(rest)
        }
        if (numbers.isEmpty() && body.isNullOrEmpty()) return null
        return Sms(text, numbers, body?.takeIf { it.isNotEmpty() })
    }

    private fun addresses(s: String) = s.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    fun mailto(text: String): Email? {
        val rest = text.substring(7)
        val q = rest.indexOf('?')
        val path = if (q < 0) rest else rest.substring(0, q)
        val params = if (q < 0) emptyList() else parseQuery(rest.substring(q + 1), false)
        val to = addresses(percentDecode(path)) + params.allValues("to").flatMap(::addresses)
        val cc = params.allValues("cc").flatMap(::addresses)
        val bcc = params.allValues("bcc").flatMap(::addresses)
        val subject = params.firstValue("subject")
        val body = params.firstValue("body")
        if (to.isEmpty() && cc.isEmpty() && bcc.isEmpty() && subject == null && body == null) return null
        return Email(text, to, cc, bcc, subject, body)
    }

    fun matmsg(text: String): Email? {
        val f = splitFields(text.substring("MATMSG:".length))
        val to = f.allValues("TO").flatMap(::addresses)
        val subject = f.firstValue("SUB")?.takeIf { it.isNotEmpty() }
        val body = f.firstValue("BODY")?.takeIf { it.isNotEmpty() }
        if (to.isEmpty() && subject == null && body == null) return null
        return Email(text, to, emptyList(), emptyList(), subject, body)
    }

    private val Q_COORD = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*(?:\((.*)\))?\s*$""", RegexOption.DOT_MATCHES_ALL)

    fun geo(text: String): Geo? {
        val rest = text.substring(4)
        val qi = rest.indexOf('?')
        val path = (if (qi < 0) rest else rest.substring(0, qi)).substringBefore(';')
        val params = if (qi < 0) emptyList() else parseQuery(rest.substring(qi + 1), true)
        val c = path.split(',').map { it.trim().toDoubleOrNull() }
        var lat = c.getOrNull(0)?.takeIf { it in -90.0..90.0 }
        var lon = c.getOrNull(1)?.takeIf { it in -180.0..180.0 }
        if (lat == null || lon == null) { lat = null; lon = null }
        val alt = if (lat != null) c.getOrNull(2) else null
        var query = params.firstValue("q")?.takeIf { it.isNotBlank() }
        if (query != null) {
            val m = Q_COORD.matchEntire(query)
            if (m != null) {
                val qlat = m.groupValues[1].toDouble()
                val qlon = m.groupValues[2].toDouble()
                if (qlat in -90.0..90.0 && qlon in -180.0..180.0 && (lat == null || (lat == 0.0 && lon == 0.0))) {
                    lat = qlat; lon = qlon
                    query = m.groupValues[3].ifBlank { null }
                }
            }
        }
        if (lat == null && query == null) return null
        return Geo(text, lat, lon, alt, query)
    }

    // ---- Payments ---------------------------------------------------------------------------

    private val EPC_AMOUNT = Regex("""^([A-Za-z]{3})\s*(\d+(?:[.,]\d{1,2})?)$""")

    fun epc(text: String): Payment.Epc? {
        val lines = text.split(Regex("\r\n|\n|\r")).map { it.trim() }
        if (lines.firstOrNull() != "BCD") return null
        val id = lines.getOrNull(3)?.uppercase()
        if (id != "SCT" && id != "INST") return null
        val iban = lines.getOrNull(6)?.replace(" ", "")?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        val amountField = lines.getOrNull(7).orEmpty()
        var currency = "EUR"
        var amount: BigDecimal? = null
        if (amountField.isNotEmpty()) {
            val m = EPC_AMOUNT.matchEntire(amountField)
            if (m != null) {
                currency = m.groupValues[1].uppercase()
                amount = m.groupValues[2].replace(',', '.').toBigDecimalOrNull()
            }
        }
        fun l(i: Int) = lines.getOrNull(i)?.takeIf { it.isNotEmpty() }
        return Payment.Epc(
            raw = text,
            version = l(1),
            beneficiary = l(5),
            iban = iban,
            ibanValid = ibanValid(iban),
            bic = l(4)?.uppercase(),
            amount = amount,
            currency = currency,
            purpose = l(8),
            reference = l(9),
            remittance = l(10),
            information = l(11),
        )
    }

    fun ibanValid(iban: String): Boolean {
        if (iban.length !in 15..34 || !iban.all { it.isLetterOrDigit() && it.code < 128 }) return false
        val r = iban.substring(4) + iban.substring(0, 4)
        val sb = StringBuilder()
        for (c in r) sb.append(if (c.isDigit()) c.toString() else (c.uppercaseChar() - 'A' + 10).toString())
        return BigInteger(sb.toString()).mod(BigInteger.valueOf(97)) == BigInteger.ONE
    }

    val CRYPTO_SCHEMES = setOf(
        "bitcoin", "bitcoincash", "litecoin", "ethereum", "dogecoin", "monero", "dash", "zcash", "solana", "tron", "ripple",
    )

    fun crypto(text: String, scheme: String): Payment.Crypto? {
        val rest = text.substring(scheme.length + 1).removePrefix("//")
        val q = rest.indexOf('?')
        val path = percentDecode(if (q < 0) rest else rest.substring(0, q))
        val params = if (q < 0) emptyList() else parseQuery(rest.substring(q + 1), false)
        var address = path.removePrefix("pay-").substringBefore('@').substringBefore('/').trim()
        if (address.isEmpty()) address = params.firstValue("address")?.trim().orEmpty()
        if (address.isEmpty()) return null
        val amount = (params.firstValue("amount") ?: params.firstValue("value"))?.takeIf { it.isNotEmpty() }
        val others = LinkedHashMap<String, String>()
        for ((k, v) in params) if (k !in setOf("amount", "label", "message") && k !in others) others[k] = v
        return Payment.Crypto(text, scheme, address, amount, params.firstValue("label"), params.firstValue("message"), others)
    }

    // ---- OTP --------------------------------------------------------------------------------

    fun otp(text: String): Otp {
        val lower = text.lowercase()
        if (lower.startsWith("otpauth-migration:")) {
            return Otp(text, OtpKind.MIGRATION, null, null, null, null, null, null, null)
        }
        val rest = text.substring("otpauth://".length.coerceAtMost(text.length))
        val slash = rest.indexOf('/')
        val typeStr = (if (slash < 0) rest.substringBefore('?') else rest.substring(0, slash)).lowercase()
        val kind = when (typeStr) { "totp" -> OtpKind.TOTP; "hotp" -> OtpKind.HOTP; else -> OtpKind.UNKNOWN }
        val afterType = if (slash < 0) "" else rest.substring(slash + 1)
        val q = afterType.indexOf('?')
        val label = percentDecode(if (q < 0) afterType else afterType.substring(0, q)).trim()
        val params = parseQuery(if (q >= 0) afterType.substring(q + 1) else rest.substringAfter('?', ""), false)
        var issuer: String? = null
        var account: String? = label.ifEmpty { null }
        val colon = label.indexOf(':')
        if (colon >= 0) {
            issuer = label.substring(0, colon).trim().ifEmpty { null }
            account = label.substring(colon + 1).trim().ifEmpty { null }
        }
        issuer = params.firstValue("issuer")?.trim()?.ifEmpty { null } ?: issuer
        return Otp(
            raw = text,
            kind = kind,
            issuer = issuer,
            account = account,
            secret = params.firstValue("secret")?.ifEmpty { null },
            algorithm = params.firstValue("algorithm")?.ifEmpty { null },
            digits = params.firstValue("digits")?.toIntOrNull(),
            period = params.firstValue("period")?.toIntOrNull(),
            counter = params.firstValue("counter")?.toLongOrNull(),
        )
    }
}
