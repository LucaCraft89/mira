// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

/** Chooses the camera frame-rate range to request for a target fps. */
object FpsRanges {
    /**
     * @param supported ranges as (lower, upper) the camera advertises
     * @return the range to request, or null to keep the camera's default (when nothing suitable exists)
     *
     * Also asked for at 30 fps: many phones default to a wide range such as 15-30, in which auto exposure quietly
     * drops to ~15 fps in dim light (seen on a Pixel 8a: 16 fps analysis against a 30 fps target). Pinning the
     * range keeps the frame rate steady and the exposure short, which is what tracking and blur need; it costs
     * a little brightness in the dark. On a camera that already defaults to 30-30 the request changes nothing.
     */
    fun choose(target: Int, supported: Collection<Pair<Int, Int>>): Pair<Int, Int>? {
        val candidates = supported.filter { (lo, hi) -> hi >= target && lo <= target }
        if (candidates.isEmpty()) return null
        // Tightest range that still reaches the target: highest lower bound, then lowest upper bound.
        return candidates.maxWithOrNull(compareBy<Pair<Int, Int>>({ it.first }, { -it.second }))
    }

    fun describe(range: Pair<Int, Int>?): String = range?.let { "${it.first}-${it.second}" } ?: "default"
}
