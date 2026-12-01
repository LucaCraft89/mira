// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

enum class DotShape { SQUARE, ROUNDED, CIRCLE, DIAMOND }
enum class EyeFrameShape { SQUARE, ROUNDED, CIRCLE }
enum class EyeBallShape { SQUARE, ROUNDED, CIRCLE, DIAMOND }
enum class GradientKind { LINEAR, RADIAL }

/**
 * Gradient applied to the foreground. Linear: [angleDegrees] 0 = left to right, 90 = top to
 * bottom. Radial: start colour in the centre, end colour at the edge-midpoint radius.
 */
data class QrGradient(
    val kind: GradientKind,
    val startColor: Int,
    val endColor: Int,
    val angleDegrees: Float = 0f,
)

/**
 * Opaque logo handle: the pixels live with the caller (app or SVG href). Fractions are relative
 * to the data-region side (quiet zone excluded). [paddingFraction] is added on every side.
 */
data class QrLogo(
    val handle: String,
    val widthFraction: Float,
    val heightFraction: Float,
    val paddingFraction: Float = 0.02f,
) {
    init {
        require(widthFraction > 0f && widthFraction <= 1f) { "widthFraction" }
        require(heightFraction > 0f && heightFraction <= 1f) { "heightFraction" }
        require(paddingFraction >= 0f && paddingFraction <= 0.5f) { "paddingFraction" }
    }
}

/**
 * Immutable style. Colours are ARGB ints. [quietZoneModules] is the margin to pass to
 * [QrEncoder.encode]; the matrix' own quiet zone is authoritative when rendering.
 */
data class QrStyle(
    val foreground: Int = 0xFF000000.toInt(),
    val background: Int = 0xFFFFFFFF.toInt(),
    val gradient: QrGradient? = null,
    val dotShape: DotShape = DotShape.SQUARE,
    val eyeFrameShape: EyeFrameShape = EyeFrameShape.SQUARE,
    val eyeBallShape: EyeBallShape = EyeBallShape.SQUARE,
    val logo: QrLogo? = null,
    val quietZoneModules: Int = 4,
) {
    init {
        require(quietZoneModules >= 0) { "quietZoneModules" }
    }

    /** Stable single-line JSON with fixed key order; parse with [fromJson]. */
    fun toJson(): String {
        val sb = StringBuilder("{\"v\":1")
        sb.append(",\"fg\":").append(jsonStr(hex(foreground)))
        sb.append(",\"bg\":").append(jsonStr(hex(background)))
        sb.append(",\"gradient\":")
        if (gradient == null) sb.append("null") else {
            sb.append("{\"kind\":").append(jsonStr(gradient.kind.name))
                .append(",\"start\":").append(jsonStr(hex(gradient.startColor)))
                .append(",\"end\":").append(jsonStr(hex(gradient.endColor)))
                .append(",\"angle\":").append(gradient.angleDegrees).append('}')
        }
        sb.append(",\"dot\":").append(jsonStr(dotShape.name))
        sb.append(",\"eyeFrame\":").append(jsonStr(eyeFrameShape.name))
        sb.append(",\"eyeBall\":").append(jsonStr(eyeBallShape.name))
        sb.append(",\"logo\":")
        if (logo == null) sb.append("null") else {
            sb.append("{\"handle\":").append(jsonStr(logo.handle))
                .append(",\"w\":").append(logo.widthFraction)
                .append(",\"h\":").append(logo.heightFraction)
                .append(",\"pad\":").append(logo.paddingFraction).append('}')
        }
        sb.append(",\"quiet\":").append(quietZoneModules).append('}')
        return sb.toString()
    }

    companion object {
        /** Unknown enum names fall back to the default shape; missing keys use defaults. */
        fun fromJson(json: String): QrStyle {
            @Suppress("UNCHECKED_CAST")
            val o = MiniJson(json).parse() as? Map<String, Any?> ?: throw IllegalArgumentException("not an object")
            val d = QrStyle()
            fun color(v: Any?, def: Int) = (v as? String)?.let { parseHex(it) } ?: def
            fun num(v: Any?, def: Float) = (v as? Double)?.toFloat() ?: def
            @Suppress("UNCHECKED_CAST")
            val g = (o["gradient"] as? Map<String, Any?>)?.let {
                QrGradient(
                    kind = enumOr(it["kind"], GradientKind.LINEAR),
                    startColor = color(it["start"], d.foreground),
                    endColor = color(it["end"], d.foreground),
                    angleDegrees = num(it["angle"], 0f),
                )
            }
            @Suppress("UNCHECKED_CAST")
            val l = (o["logo"] as? Map<String, Any?>)?.let {
                QrLogo(
                    handle = it["handle"] as? String ?: "",
                    widthFraction = num(it["w"], 0.2f),
                    heightFraction = num(it["h"], 0.2f),
                    paddingFraction = num(it["pad"], 0.02f),
                )
            }
            return QrStyle(
                foreground = color(o["fg"], d.foreground),
                background = color(o["bg"], d.background),
                gradient = g,
                dotShape = enumOr(o["dot"], d.dotShape),
                eyeFrameShape = enumOr(o["eyeFrame"], d.eyeFrameShape),
                eyeBallShape = enumOr(o["eyeBall"], d.eyeBallShape),
                logo = l,
                quietZoneModules = (o["quiet"] as? Double)?.toInt() ?: d.quietZoneModules,
            )
        }

        private inline fun <reified E : Enum<E>> enumOr(v: Any?, def: E): E =
            enumValues<E>().firstOrNull { it.name == v } ?: def

        private fun hex(c: Int) = "#" + (c.toLong() and 0xFFFFFFFFL).toString(16).uppercase().padStart(8, '0')
        private fun parseHex(s: String): Int = s.removePrefix("#").toLong(16).toInt()

        private fun jsonStr(s: String): String {
            val sb = StringBuilder("\"")
            for (ch in s) when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch.code < 0x20 -> sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                else -> sb.append(ch)
            }
            return sb.append('"').toString()
        }
    }
}

/** Minimal JSON parser: objects, strings, numbers, null, booleans, arrays. */
private class MiniJson(private val s: String) {
    private var i = 0

    fun parse(): Any? {
        val v = value()
        ws()
        require(i == s.length) { "trailing data at $i" }
        return v
    }

    private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }

    private fun value(): Any? {
        ws()
        require(i < s.length) { "unexpected end" }
        return when (val c = s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> str()
            't' -> lit("true", true)
            'f' -> lit("false", false)
            'n' -> lit("null", null)
            else -> if (c == '-' || c.isDigit()) num() else throw IllegalArgumentException("bad char '$c' at $i")
        }
    }

    private fun lit(word: String, v: Any?): Any? {
        require(s.startsWith(word, i)) { "bad literal at $i" }
        i += word.length
        return v
    }

    private fun num(): Double {
        val st = i
        while (i < s.length && s[i] in "+-0123456789.eE") i++
        return s.substring(st, i).toDouble()
    }

    private fun str(): String {
        i++
        val sb = StringBuilder()
        while (true) {
            require(i < s.length) { "unterminated string" }
            val c = s[i++]
            if (c == '"') return sb.toString()
            if (c != '\\') { sb.append(c); continue }
            when (val e = s[i++]) {
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                'b' -> sb.append('\b')
                'f' -> sb.append('\u000C')
                'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                else -> sb.append(e)
            }
        }
    }

    private fun arr(): List<Any?> {
        i++
        val out = ArrayList<Any?>()
        ws()
        if (s[i] == ']') { i++; return out }
        while (true) {
            out += value(); ws()
            if (s[i++] == ']') return out
        }
    }

    private fun obj(): Map<String, Any?> {
        i++
        val out = LinkedHashMap<String, Any?>()
        ws()
        if (s[i] == '}') { i++; return out }
        while (true) {
            ws()
            val k = str(); ws()
            require(s[i++] == ':') { "expected ':'" }
            out[k] = value(); ws()
            if (s[i++] == '}') return out
        }
    }
}
