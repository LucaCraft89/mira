// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner

/** Look of the outlines drawn into the camera frame (the UI owns the theme, so it tells the controller). */
data class OverlayStyle(
    /** ARGB of the docked (selected) code's outline. */
    val dockedColor: Int = 0xFF6750A4.toInt(),
    /** ARGB of the other codes' outlines. */
    val otherColor: Int = 0xD9FFFFFF.toInt(),
    /** Screen density (px per dp) so stroke widths match the Compose overlay. */
    val density: Float = 3f,
)
