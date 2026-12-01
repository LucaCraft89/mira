// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

import java.net.IDN
import java.util.Locale

enum class LinkWarning {
    PUNYCODE_OR_LOOKALIKE,
    RAW_IP_HOST,
    INSECURE_HTTP,
    URL_SHORTENER,
    USERINFO_TRICK,
    NON_WEB_SCHEME,
    BLOCKED_SCHEME,
}

/**
 * @property url the full URL as scanned (trimmed).
 * @property host ASCII (punycode) host, lower-case, or null when the URL has none.
 * @property registrableDomain eTLD+1 in ASCII form; the normalised address for IP hosts; null if no host.
 */
data class LinkAnalysis(
    val url: String,
    val scheme: String?,
    val host: String?,
    val registrableDomain: String?,
    val warnings: Set<LinkWarning>,
) {
    /** `intent:`, `file:`, `content:` (and script/data schemes) must never be opened. */
    val isBlocked: Boolean get() = LinkWarning.BLOCKED_SCHEME in warnings
    val hasWarnings: Boolean get() = warnings.isNotEmpty()
}

/** Offline link analysis. Pure string handling: never uses `Intent.parseUri` or `java.net.URI`. */
object LinkSafety {
    private val BLOCKED = setOf("intent", "file", "content", "javascript", "data", "vbscript")
    private val HIERARCHICAL_WEB = setOf("http", "https", "ftp", "ws", "wss")
    private val SCHEME_RE = Regex("""^([A-Za-z][A-Za-z0-9+.\-]*):""")
    private val NUMERIC_PART = Regex("""^(0[xX][0-9a-fA-F]*|[0-9]+)$""")

    val SHORTENERS: Set<String> = setOf(
        "bit.ly", "t.co", "tinyurl.com", "goo.gl", "ow.ly", "is.gd", "buff.ly", "rebrand.ly", "cutt.ly",
        "shorturl.at", "tiny.cc", "lnkd.in", "t.ly", "rb.gy", "s.id", "qr.link", "v.gd", "bl.ink", "bit.do",
        "adf.ly", "tr.im", "clck.ru", "x.co", "amzn.to", "fb.me", "ift.tt", "dlvr.it", "mcaf.ee", "po.st",
        "short.io", "smarturl.it", "tiny.one", "lc.cx", "soo.gd", "shorte.st", "qrco.de", "1url.com",
        "urlz.fr", "t2m.io", "snip.ly", "g.co", "lnk.to", "ctt.ec", "hyperurl.co", "bitly.com", "tinyurl.is",
        "short.link", "shorturl.com", "u.to", "n9.cl", "l.ead.me", "zpr.io", "gg.gg", "tny.im",
    )

    fun analyze(
        url: String,
        spoof: SpoofDetector = SpoofDetector.None,
        psl: PublicSuffixList = PublicSuffixList.default,
    ): LinkAnalysis {
        val full = url.trim()
        // Browsers drop tabs/newlines and other control characters inside URLs; do the same before analysis.
        val s = full.filter { it.code >= 0x20 && it.code != 0x7f }.trimStart()
        val scheme = SCHEME_RE.find(s)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val warnings = LinkedHashSet<LinkWarning>()

        if (scheme != null && scheme in BLOCKED) {
            warnings.add(LinkWarning.BLOCKED_SCHEME)
            return LinkAnalysis(full, scheme, null, null, warnings)
        }
        if (scheme == "http") warnings.add(LinkWarning.INSECURE_HTTP)
        else if (scheme != null && scheme != "https") warnings.add(LinkWarning.NON_WEB_SCHEME)

        var rest = if (scheme != null) s.substring(scheme.length + 1) else s
        val webLike = scheme == null || scheme in HIERARCHICAL_WEB
        val hasAuthority: Boolean
        if (webLike) {
            // Browsers tolerate "https:/x", "https:\\x" and "https:x"; so do we.
            rest = rest.trimStart('/', '\\')
            hasAuthority = true
        } else if (rest.startsWith("//")) {
            rest = rest.substring(2)
            hasAuthority = true
        } else {
            hasAuthority = false
        }
        if (!hasAuthority) return LinkAnalysis(full, scheme, null, null, warnings)

        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' || (webLike && it == '\\') }
        val authority = if (end < 0) rest else rest.substring(0, end)
        val at = authority.lastIndexOf('@')
        if (at >= 0) {
            if (authority.substring(0, at).isNotEmpty()) warnings.add(LinkWarning.USERINFO_TRICK)
        }
        val hostPort = authority.substring(at + 1)

        var hostRaw: String
        var ipv6 = false
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            hostRaw = if (close < 0) hostPort.substring(1) else hostPort.substring(1, close)
            ipv6 = true
        } else {
            hostRaw = hostPort.substringBefore(':')
        }
        hostRaw = percentDecode(hostRaw).replace('。', '.').replace('．', '.').replace('｡', '.')
            .lowercase(Locale.ROOT).trimEnd('.')
        if (hostRaw.isEmpty()) return LinkAnalysis(full, scheme, null, null, warnings)

        if (ipv6) {
            warnings.add(LinkWarning.RAW_IP_HOST)
            return LinkAnalysis(full, scheme, "[$hostRaw]", hostRaw, warnings)
        }

        val ip = analyzeIpv4(hostRaw)
        if (ip != null) {
            warnings.add(LinkWarning.RAW_IP_HOST)
            return LinkAnalysis(full, scheme, hostRaw, ip.ifEmpty { hostRaw }, warnings)
        }

        // Normalise to both forms.
        val nonAscii = hostRaw.any { it.code > 127 }
        val ascii = toAscii(hostRaw)
        val unicode = toUnicode(ascii ?: hostRaw)
        val asciiHost = ascii ?: hostRaw
        if (nonAscii || asciiHost.split('.').any { it.startsWith("xn--") }) {
            warnings.add(LinkWarning.PUNYCODE_OR_LOOKALIKE)
        }
        if (runCatching { spoof.isSuspicious(unicode) }.getOrDefault(false)) {
            warnings.add(LinkWarning.PUNYCODE_OR_LOOKALIKE)
        }

        val regUnicode = psl.registrableDomain(unicode)
        val registrable = if (regUnicode == null) asciiHost else (toAscii(regUnicode) ?: regUnicode)
        if (registrable in SHORTENERS) warnings.add(LinkWarning.URL_SHORTENER)

        return LinkAnalysis(full, scheme, asciiHost, registrable, warnings)
    }

    private fun toAscii(host: String): String? =
        runCatching { IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase(Locale.ROOT) }.getOrNull()

    private fun toUnicode(host: String): String =
        runCatching { IDN.toUnicode(host, IDN.ALLOW_UNASSIGNED).lowercase(Locale.ROOT) }.getOrDefault(host)

    /**
     * Returns null if [host] is not an IPv4 literal in any browser-accepted notation (dotted, decimal,
     * hex, octal, shortened). Otherwise the normalised dotted quad, or "" if numeric-looking but invalid.
     */
    private fun analyzeIpv4(host: String): String? {
        val parts = host.split('.')
        if (parts.any { !NUMERIC_PART.matches(it) }) return null
        if (parts.size > 4) return ""
        val values = parts.map { p ->
            when {
                p.startsWith("0x") || p.startsWith("0X") -> if (p.length == 2) 0L else p.substring(2).toLongOrNull(16)
                p.length > 1 && p.startsWith("0") -> p.substring(1).toLongOrNull(8)
                else -> p.toLongOrNull(10)
            }
        }
        if (values.any { it == null }) return ""
        val v = values.map { it!! }
        for (i in 0 until v.size - 1) if (v[i] > 255) return ""
        val lastMax = 1L shl (8 * (5 - v.size))
        if (v.last() >= lastMax) return ""
        var addr = v.last()
        for (i in 0 until v.size - 1) addr += v[i] shl (8 * (3 - i))
        return "${(addr shr 24) and 255}.${(addr shr 16) and 255}.${(addr shr 8) and 255}.${addr and 255}"
    }
}
