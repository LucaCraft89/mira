// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

import kotlin.math.abs

object SvgWriter {

    /**
     * Produces a compact SVG. When the style has a logo, an `<image>` is emitted if [logoHref]
     * (typically a data URI) is given, otherwise an empty placeholder `<rect id="logo">`.
     * [sizePx] is the intrinsic width/height; the viewBox is in module units.
     */
    fun write(matrix: QrMatrix, style: QrStyle, logoHref: String? = null, sizePx: Int = 512): String {
        val scene = QrGeometry.scene(matrix, style)
        val s = fmt(scene.canvasSize)
        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"")
            .append(" viewBox=\"0 0 ").append(s).append(' ').append(s).append("\" width=\"").append(sizePx)
            .append("\" height=\"").append(sizePx).append("\">")

        val g = style.gradient
        val gg = scene.gradient
        if (g != null && gg != null) {
            sb.append("<defs>")
            if (gg.kind == GradientKind.LINEAR) {
                sb.append("<linearGradient id=\"g\" gradientUnits=\"userSpaceOnUse\" x1=\"").append(fmt(gg.x1))
                    .append("\" y1=\"").append(fmt(gg.y1)).append("\" x2=\"").append(fmt(gg.x2))
                    .append("\" y2=\"").append(fmt(gg.y2)).append("\">")
                stops(sb, g)
                sb.append("</linearGradient>")
            } else {
                sb.append("<radialGradient id=\"g\" gradientUnits=\"userSpaceOnUse\" cx=\"").append(fmt(gg.x1))
                    .append("\" cy=\"").append(fmt(gg.y1)).append("\" r=\"").append(fmt(gg.radius)).append("\">")
                stops(sb, g)
                sb.append("</radialGradient>")
            }
            sb.append("</defs>")
        }

        if (alpha(style.background) != 0) {
            sb.append("<rect width=\"").append(s).append("\" height=\"").append(s).append("\" fill=\"")
                .append(rgb(style.background)).append('"')
            opacityAttr(sb, "fill-opacity", style.background)
            sb.append("/>")
        }

        sb.append("<path fill-rule=\"evenodd\" fill=\"")
        if (g != null) sb.append("url(#g)") else sb.append(rgb(style.foreground))
        sb.append('"')
        if (g == null) opacityAttr(sb, "fill-opacity", style.foreground)
        sb.append(" d=\"").append(pathData(scene.foreground)).append("\"/>")

        scene.logoBox?.let { b ->
            if (logoHref != null) {
                sb.append("<image x=\"").append(fmt(b.x)).append("\" y=\"").append(fmt(b.y))
                    .append("\" width=\"").append(fmt(b.w)).append("\" height=\"").append(fmt(b.h))
                    .append("\" preserveAspectRatio=\"xMidYMid meet\" href=\"").append(escapeAttr(logoHref)).append("\"/>")
            } else {
                sb.append("<rect id=\"logo\" x=\"").append(fmt(b.x)).append("\" y=\"").append(fmt(b.y))
                    .append("\" width=\"").append(fmt(b.w)).append("\" height=\"").append(fmt(b.h))
                    .append("\" fill=\"none\"/>")
            }
        }
        sb.append("</svg>")
        return sb.toString()
    }

    private fun stops(sb: StringBuilder, g: QrGradient) {
        for ((off, c) in listOf("0" to g.startColor, "1" to g.endColor)) {
            sb.append("<stop offset=\"").append(off).append("\" stop-color=\"").append(rgb(c)).append('"')
            opacityAttr(sb, "stop-opacity", c)
            sb.append("/>")
        }
    }

    private fun opacityAttr(sb: StringBuilder, name: String, argb: Int) {
        val a = alpha(argb)
        if (a != 255) sb.append(' ').append(name).append("=\"").append(fmt(a / 255.0)).append('"')
    }

    private fun alpha(argb: Int) = (argb ushr 24) and 0xFF
    private fun rgb(argb: Int) = "#" + (argb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

    private fun escapeAttr(s: String) =
        s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    /** Absolute M/L/H/V/C/Z path data with at most 3 decimals. */
    fun pathData(cmds: List<PathCmd>): String {
        val sb = StringBuilder()
        var cx = 0.0
        var cy = 0.0
        for (c in cmds) when (c) {
            is PathCmd.MoveTo -> { sb.append('M').append(fmt(c.x)).append(' ').append(fmt(c.y)); cx = c.x; cy = c.y }
            is PathCmd.LineTo -> {
                if (c.y == cy) sb.append('H').append(fmt(c.x))
                else if (c.x == cx) sb.append('V').append(fmt(c.y))
                else sb.append('L').append(fmt(c.x)).append(' ').append(fmt(c.y))
                cx = c.x; cy = c.y
            }
            is PathCmd.CubicTo -> {
                sb.append('C').append(fmt(c.x1)).append(' ').append(fmt(c.y1)).append(' ')
                    .append(fmt(c.x2)).append(' ').append(fmt(c.y2)).append(' ')
                    .append(fmt(c.x)).append(' ').append(fmt(c.y))
                cx = c.x; cy = c.y
            }
            PathCmd.Close -> sb.append('Z')
        }
        return sb.toString()
    }

    /** Number with up to 3 decimals, trailing zeros trimmed, never scientific notation. */
    internal fun fmt(d: Double): String {
        val r = Math.round(d * 1000)
        if (r == 0L) return "0"
        val neg = r < 0
        val a = abs(r)
        val whole = a / 1000
        val frac = (a % 1000).toString().padStart(3, '0').trimEnd('0')
        return (if (neg) "-" else "") + whole + (if (frac.isEmpty()) "" else ".$frac")
    }
}
