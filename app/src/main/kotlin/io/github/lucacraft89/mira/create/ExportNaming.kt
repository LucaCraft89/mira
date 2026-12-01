// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class ExportFormat(val extension: String, val mimeType: String) {
    PNG("png", "image/png"),
    SVG("svg", "image/svg+xml"),
}

enum class ExportResolution(val px: Int) {
    R512(512), R1024(1024), R2048(2048), R4096(4096);

    companion object {
        val Default = R1024
    }
}

/** Pure export file naming. */
object ExportNaming {
    const val MAX_SLUG = 24
    private val SCHEME = Regex("^[a-z][a-z0-9+.-]*:(//)?")
    private val NON_SLUG = Regex("[^a-z0-9]+")
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** Lower-case ASCII slug of [hint] without scheme / "www.", at most [MAX_SLUG] characters. */
    fun slug(hint: String): String {
        var s = hint.trim().lowercase()
        s = s.replaceFirst(SCHEME, "").removePrefix("www.")
        s = NON_SLUG.replace(s, "-").trim('-')
        if (s.length > MAX_SLUG) s = s.take(MAX_SLUG).trimEnd('-')
        return s
    }

    /** `mira-qr-<type>[-<slug>]-<yyyyMMdd-HHmmss>.<ext>`. */
    fun fileName(
        type: CreateType,
        hint: String,
        format: ExportFormat,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val slug = slug(hint)
        val stamp = STAMP.format(Instant.ofEpochMilli(nowMillis).atZone(zone))
        val mid = if (slug.isEmpty()) "" else "-$slug"
        return "mira-qr-${type.token}$mid-$stamp.${format.extension}"
    }
}
