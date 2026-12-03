// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

/**
 * Caps the analysis stream's resolution. CameraX treats the requested size only as a preference: with its default
 * 4:3 aspect strategy a 1920x1080 request was served as 3264x2448 on a Xiaomi 22101316UG, which made every decode
 * ~110 ms and pushed the frame age past 300 ms. The filter below is applied to CameraX's ordered candidate list.
 */
object AnalysisSizes {
    /**
     * @param candidates (width, height) in CameraX's preference order (either orientation)
     * @param maxShortEdge largest acceptable short edge; the long edge may be up to 16:9 of it
     * @return the candidates within the cap, order kept; when none fits, the single smallest candidate
     */
    fun filter(candidates: List<Pair<Int, Int>>, maxShortEdge: Int): List<Pair<Int, Int>> {
        if (candidates.isEmpty()) return candidates
        val maxLong = maxShortEdge * 16 / 9
        val within = candidates.filter { (w, h) -> minOf(w, h) <= maxShortEdge && maxOf(w, h) <= maxLong }
        return within.ifEmpty { listOf(candidates.minBy { (w, h) -> w.toLong() * h }) }
    }
}
