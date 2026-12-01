// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure HSV / hex colour helpers for the custom colour picker (no android.graphics.Color). */
object ColorMath {
    /** [h] 0..360, [s] and [v] 0..1. */
    data class Hsv(val h: Float, val s: Float, val v: Float)

    fun toHsv(argb: Int): Hsv {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val h = when {
            d == 0f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return Hsv(h, if (max == 0f) 0f else d / max, max)
    }

    /** ARGB for the HSV triple; [alpha] 0..255. */
    fun fromHsv(h: Float, s: Float, v: Float, alpha: Int = 255): Int {
        val hh = ((h % 360f) + 360f) % 360f
        val ss = s.coerceIn(0f, 1f)
        val vv = v.coerceIn(0f, 1f)
        val c = vv * ss
        val x = c * (1f - abs((hh / 60f) % 2f - 1f))
        val m = vv - c
        val (r, g, b) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255f).roundToInt().coerceIn(0, 255)
        return (alpha.coerceIn(0, 255) shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** "#RRGGBB" (alpha dropped). */
    fun toHex(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

    /** Parses "RGB", "RRGGBB" or "AARRGGBB" with optional leading '#'; 3/6 digits give an opaque colour. */
    fun parseHex(input: String): Int? {
        val s = input.trim().removePrefix("#")
        if (s.isEmpty() || s.any { it !in "0123456789abcdefABCDEF" }) return null
        return when (s.length) {
            3 -> {
                val r = s[0].digitToInt(16) * 17
                val g = s[1].digitToInt(16) * 17
                val b = s[2].digitToInt(16) * 17
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            6 -> (0xFF shl 24) or s.toInt(16)
            8 -> s.toLong(16).toInt()
            else -> null
        }
    }

    /** Opaque copy of a colour. */
    fun opaque(argb: Int): Int = argb or (0xFF shl 24)
}
