// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.qrgen

enum class EcLevel { L, M, Q, H }

/** One of the three 7x7 finder patterns, in data-module coordinates (quiet zone excluded). */
data class FinderRegion(val x: Int, val y: Int) {
    fun contains(mx: Int, my: Int) = mx in x until x + 7 && my in y until y + 7

    /** The outer 1-module ring. */
    fun isFrame(mx: Int, my: Int) = contains(mx, my) && (mx == x || mx == x + 6 || my == y || my == y + 6)

    /** The central 3x3 block. */
    fun isBall(mx: Int, my: Int) = mx in x + 2..x + 4 && my in y + 2..y + 4
}

/**
 * Boolean module grid. Coordinates are data-module coordinates (0 until [moduleCount]);
 * the quiet zone is only a margin of [quietZone] modules added around it when rendering.
 */
class QrMatrix(
    val text: String,
    /** Effective EC level actually used (may be higher than requested). */
    val ecLevel: EcLevel,
    val moduleCount: Int,
    val quietZone: Int,
    private val bits: BooleanArray,
) {
    init {
        require(bits.size == moduleCount * moduleCount)
        require(quietZone >= 0)
    }

    /** Total side in modules including the quiet zone. */
    val size: Int get() = moduleCount + 2 * quietZone

    fun isDark(x: Int, y: Int): Boolean =
        x in 0 until moduleCount && y in 0 until moduleCount && bits[y * moduleCount + x]

    val finderRegions: List<FinderRegion> = listOf(
        FinderRegion(0, 0),
        FinderRegion(moduleCount - 7, 0),
        FinderRegion(0, moduleCount - 7),
    )

    fun isFinderModule(x: Int, y: Int): Boolean = finderRegions.any { it.contains(x, y) }

    /** Fraction of the symbol area that can safely be covered by a logo at this EC level. */
    val safeLogoAreaFraction: Double get() = QrEncoder.safeLogoAreaFraction(ecLevel)
}
