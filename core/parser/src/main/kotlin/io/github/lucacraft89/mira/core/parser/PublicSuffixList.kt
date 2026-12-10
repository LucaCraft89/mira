// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

/**
 * Public suffix list matcher implementing the full algorithm from publicsuffix.org
 * (normal, wildcard `*.x` and exception `!x` rules; default rule `*`).
 */
class PublicSuffixList(
    private val exact: Set<String>,
    private val wildcard: Set<String>,
    private val exceptions: Set<String>,
) {
    /** Number of trailing labels that form the public suffix of [labels] (lower-case, Unicode form). */
    fun publicSuffixLength(labels: List<String>): Int {
        val n = labels.size
        fun suffix(k: Int) = labels.subList(n - k, n).joinToString(".")
        var best = 1
        var exception = -1
        for (k in 1..n) {
            val s = suffix(k)
            if (s in exceptions) exception = k
            if (s in exact || (k >= 2 && suffix(k - 1) in wildcard)) best = k
        }
        return if (exception >= 0) exception - 1 else best
    }

    /** True when [label] (lower-case, Unicode form) is itself a listed single-label suffix, i.e. a real TLD. */
    fun isTld(label: String): Boolean = label in exact

    /**
     * eTLD+1 of [host] (lower-case, Unicode form), or null when [host] is itself a public suffix,
     * a single label, or malformed.
     */
    fun registrableDomain(host: String): String? {
        val labels = host.trim('.').split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() }) return null
        val len = publicSuffixLength(labels)
        if (labels.size <= len) return null
        return labels.takeLast(len + 1).joinToString(".")
    }

    companion object {
        fun parse(text: String): PublicSuffixList {
            val exact = HashSet<String>()
            val wildcard = HashSet<String>()
            val exceptions = HashSet<String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("//")) continue
                val rule = line.split(Regex("\\s+"))[0].lowercase()
                when {
                    rule.startsWith("!") -> exceptions.add(rule.substring(1))
                    rule.startsWith("*.") -> wildcard.add(rule.substring(2))
                    else -> exact.add(rule)
                }
            }
            return PublicSuffixList(exact, wildcard, exceptions)
        }

        private const val RESOURCE = "/public_suffix_list.dat"

        /** Minimal list used only if the bundled resource cannot be read. */
        private const val EMERGENCY = "com\norg\nnet\nedu\ngov\nco.uk\norg.uk\ncom.au\nco.jp\ncom.br\nco.in\nco.nz\n"

        /** Loaded once from the bundled `public_suffix_list.dat`. */
        val default: PublicSuffixList by lazy {
            val text = runCatching {
                PublicSuffixList::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            parse(if (text.isNullOrBlank()) EMERGENCY else text)
        }
    }
}
