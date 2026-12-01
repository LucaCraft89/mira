// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.parser

/**
 * Detects look-alike (confusable) host names. The Android app implements this with ICU's
 * `SpoofChecker`; [JvmSpoofDetector] is a pure-JVM approximation used in tests.
 */
interface SpoofDetector {
    /** [unicodeHost] is the lower-cased host in Unicode (not punycode) form. */
    fun isSuspicious(unicodeHost: String): Boolean

    object None : SpoofDetector {
        override fun isSuspicious(unicodeHost: String) = false
    }
}

/**
 * Flags labels that mix Latin with Cyrillic or Greek (or those two together), and labels that
 * contain invisible format characters. Whole-script look-alikes are not detected here; they are
 * still warned about through the punycode/non-ASCII rule in [LinkSafety].
 */
object JvmSpoofDetector : SpoofDetector {
    private val CONFUSABLE = setOf(
        Character.UnicodeScript.LATIN, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK,
    )

    override fun isSuspicious(unicodeHost: String): Boolean {
        for (label in unicodeHost.split('.', '。', '．', '｡')) {
            val scripts = HashSet<Character.UnicodeScript>()
            var i = 0
            while (i < label.length) {
                val cp = label.codePointAt(i)
                i += Character.charCount(cp)
                if (Character.getType(cp) == Character.FORMAT.toInt()) return true
                val s = Character.UnicodeScript.of(cp)
                if (s in CONFUSABLE) scripts.add(s)
            }
            if (scripts.size >= 2) return true
        }
        return false
    }
}
