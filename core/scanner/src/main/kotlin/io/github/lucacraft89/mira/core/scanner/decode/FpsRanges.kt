// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

/** Chooses the camera frame-rate range to request for a target fps. */
object FpsRanges {
    /**
     * @param supported ranges as (lower, upper) the camera advertises
     * @return the range to request, or null to keep the camera's default (always the case for 30 fps, which is what
     * the device already runs, and when nothing suitable exists)
     */
    fun choose(target: Int, supported: Collection<Pair<Int, Int>>): Pair<Int, Int>? {
        if (target <= 30) return null
        val candidates = supported.filter { (lo, hi) -> hi >= target && lo <= target }
        if (candidates.isEmpty()) return null
        // Tightest range that still reaches the target: highest lower bound, then lowest upper bound.
        return candidates.maxWithOrNull(compareBy<Pair<Int, Int>>({ it.first }, { -it.second }))
    }

    fun describe(range: Pair<Int, Int>?): String = range?.let { "${it.first}-${it.second}" } ?: "default"
}
