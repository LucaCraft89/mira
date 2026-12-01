// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import java.time.LocalDate
import java.time.LocalTime

/** Wi-Fi, vCard, MECARD and iCalendar parsers. All return null when the payload is unusable. */
internal object TextFormats {

    // ---- Wi-Fi ----------------------------------------------------------------------------

    fun wifi(text: String): Wifi? {
        val fields = splitFields(text.substring("WIFI:".length))
        val ssid = fields.firstValue("S")?.takeIf { it.isNotEmpty() } ?: return null
        val password = fields.firstValue("P")?.takeIf { it.isNotEmpty() }
        val t = fields.firstValue("T")?.trim()
        val hidden = fields.firstValue("H")?.trim().equals("true", ignoreCase = true)
        val auth = when (t?.uppercase()) {
            null -> if (password != null) WifiAuth.WPA else WifiAuth.NONE
            "", "NOPASS", "NONE", "OPEN" -> WifiAuth.NONE
            "SAE" -> WifiAuth.WPA3
            "WEP" -> WifiAuth.WEP
            else -> {
                val u = t.orEmpty().uppercase()
                when {
                    u.contains("WPA3") || u.contains("SAE") -> WifiAuth.WPA3
                    u.contains("WPA2") -> WifiAuth.WPA2
                    u.contains("WPA") -> WifiAuth.WPA
                    u.contains("WEP") -> WifiAuth.WEP
                    password != null -> WifiAuth.WPA
                    else -> WifiAuth.NONE
                }
            }
        }
        return Wifi(text, ssid, password, auth, hidden, t)
    }

    // ---- vCard ----------------------------------------------------------------------------

    fun vcard(text: String): Contact? {
        var inCard = false
        var fn: String? = null
        var nFormatted: String? = null
        var org: String? = null
        var title: String? = null
        var note: String? = null
        val phones = ArrayList<String>()
        val emails = ArrayList<String>()
        val addrs = ArrayList<String>()
        val urls = ArrayList<String>()
        for (rawLine in ContentLines.unfold(text)) {
            val line = ContentLines.parse(rawLine) ?: continue
            if (line.name == "BEGIN") {
                if (line.value.trim().equals("VCARD", true)) { if (inCard) break; inCard = true }
                continue
            }
            if (line.name == "END") { if (line.value.trim().equals("VCARD", true)) break else continue }
            if (!inCard) continue
            when (line.name) {
                "FN" -> if (fn == null) fn = ContentLines.unescapeText(line.value).nullIfBlank()
                "N" -> if (nFormatted == null) {
                    val p = ContentLines.splitStructured(line.value)
                    fun at(i: Int) = p.getOrNull(i)?.trim().orEmpty()
                    nFormatted = listOf(at(3), at(1), at(2), at(0), at(4)).filter { it.isNotEmpty() }
                        .joinToString(" ").nullIfBlank()
                }
                "ORG" -> if (org == null) org = ContentLines.splitStructured(line.value)
                    .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").nullIfBlank()
                "TITLE" -> if (title == null) title = ContentLines.unescapeText(line.value).nullIfBlank()
                "NOTE" -> if (note == null) note = ContentLines.unescapeText(line.value).nullIfBlank()
                "TEL" -> ContentLines.unescapeText(line.value).trim().removePrefix("tel:").removePrefix("TEL:")
                    .trim().takeIf { it.isNotEmpty() }?.let(phones::add)
                "EMAIL" -> ContentLines.unescapeText(line.value).trim().removePrefix("mailto:")
                    .takeIf { it.isNotEmpty() }?.let(emails::add)
                "URL" -> ContentLines.unescapeText(line.value).trim().takeIf { it.isNotEmpty() }?.let(urls::add)
                "ADR" -> ContentLines.splitStructured(line.value).map { it.trim() }.filter { it.isNotEmpty() }
                    .joinToString(", ").takeIf { it.isNotEmpty() }?.let(addrs::add)
            }
        }
        val name = fn ?: nFormatted
        if (name == null && org == null && phones.isEmpty() && emails.isEmpty() && addrs.isEmpty() && urls.isEmpty()) {
            return null
        }
        return Contact(text, name, org, title, phones, emails, addrs, urls, note)
    }

    fun mecard(text: String): Contact? {
        val f = splitFields(text.substring("MECARD:".length))
        val rawName = f.firstValue("N")?.trim()?.ifEmpty { null }
        val name = rawName?.let {
            val i = it.indexOf(',')
            if (i < 0) it else "${it.substring(i + 1).trim()} ${it.substring(0, i).trim()}".trim()
        }
        val phones = (f.allValues("TEL") + f.allValues("TEL-AV")).map { it.trim() }.filter { it.isNotEmpty() }
        val emails = f.allValues("EMAIL").map { it.trim() }.filter { it.isNotEmpty() }
        val urls = f.allValues("URL").map { it.trim() }.filter { it.isNotEmpty() }
        val addrs = f.allValues("ADR").map { a -> a.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ") }
            .filter { it.isNotEmpty() }
        val org = f.firstValue("ORG")?.nullIfBlank()
        val note = f.firstValue("NOTE")?.nullIfBlank()
        if (name == null && org == null && phones.isEmpty() && emails.isEmpty() && addrs.isEmpty() && urls.isEmpty()) return null
        return Contact(text, name, org, null, phones, emails, addrs, urls, note)
    }

    // ---- iCalendar --------------------------------------------------------------------------

    private val DATE_RE = Regex("""^(\d{4})(\d{2})(\d{2})(?:T(\d{2})(\d{2})(\d{2})?)?(Z)?$""")

    fun eventDateTime(value: String, tzid: String?, valueIsDate: Boolean): EventDateTime? {
        val v = value.trim().replace("-", "").replace(":", "").uppercase()
        val m = DATE_RE.matchEntire(v) ?: return null
        return runCatching {
            val date = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            val hasTime = m.groupValues[4].isNotEmpty() && !valueIsDate
            val time = if (hasTime) {
                LocalTime.of(
                    m.groupValues[4].toInt(),
                    m.groupValues[5].toInt(),
                    m.groupValues[6].ifEmpty { "0" }.toInt().coerceAtMost(59),
                )
            } else null
            EventDateTime(date, time, utc = hasTime && m.groupValues[7].isNotEmpty(), tzid = if (hasTime) tzid else null)
        }.getOrNull()
    }

    fun vevent(text: String): CalendarEvent? {
        var inEvent = false
        var depth = 0 // nested components inside VEVENT (VALARM)
        var summary: String? = null
        var location: String? = null
        var description: String? = null
        var start: EventDateTime? = null
        var end: EventDateTime? = null
        for (rawLine in ContentLines.unfold(text)) {
            val line = ContentLines.parse(rawLine) ?: continue
            val v = line.value.trim().uppercase()
            if (line.name == "BEGIN") {
                if (!inEvent) { if (v == "VEVENT") inEvent = true } else depth++
                continue
            }
            if (line.name == "END") {
                if (!inEvent) continue
                if (depth > 0) depth-- else break
                continue
            }
            if (!inEvent || depth > 0) continue
            val isDate = line.param("VALUE")?.equals("DATE", true) == true
            when (line.name) {
                "SUMMARY" -> if (summary == null) summary = ContentLines.unescapeText(line.value).nullIfBlank()
                "LOCATION" -> if (location == null) location = ContentLines.unescapeText(line.value).nullIfBlank()
                "DESCRIPTION" -> if (description == null) description = ContentLines.unescapeText(line.value).nullIfBlank()
                "DTSTART" -> if (start == null) start = eventDateTime(line.value, line.param("TZID"), isDate)
                "DTEND" -> if (end == null) end = eventDateTime(line.value, line.param("TZID"), isDate)
            }
        }
        if (!inEvent) return null
        if (summary == null && start == null && end == null && location == null && description == null) return null
        return CalendarEvent(text, summary, start, end, location, description)
    }
}
