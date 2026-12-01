// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

/** zxing-cpp knobs that change from frame to frame. try-harder is always on. */
data class DecodePass(
    val tryInvert: Boolean,
    val tryRotate: Boolean,
    val tryDownscale: Boolean,
)

/**
 * Decides which options each analysis frame is decoded with. Every pass still finds ordinary
 * upright codes; the expensive extras (inverted codes, rotated 1D codes) are spread over
 * alternating frames so the common case stays fast.
 */
class ScanPlan(private val passes: List<DecodePass> = DEFAULT) {
    init {
        require(passes.isNotEmpty()) { "at least one pass is required" }
    }

    fun passFor(frameIndex: Long): DecodePass = passes[Math.floorMod(frameIndex, passes.size.toLong()).toInt()]

    companion object {
        /**
         * Chosen from the desktop baseline (tools/eval_fixtures.py): try-invert is the big win for
         * inverted codes at a modest cost; try-rotate adds nothing for QR/2D codes and roughly doubles
         * the decode time, so it only runs together with invert on every 4th frame (for 1D barcodes).
         */
        val DEFAULT = listOf(
            DecodePass(tryInvert = false, tryRotate = false, tryDownscale = true),
            DecodePass(tryInvert = true, tryRotate = false, tryDownscale = true),
            DecodePass(tryInvert = false, tryRotate = false, tryDownscale = true),
            DecodePass(tryInvert = true, tryRotate = true, tryDownscale = true),
        )

        /** Everything on: used for still images (gallery, share-in) where latency does not matter. */
        val STILL = DecodePass(tryInvert = true, tryRotate = true, tryDownscale = true)
    }
}
