// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.motion

import io.github.lucacraft89.mira.core.scanner.debug.MotionHint
import io.github.lucacraft89.mira.core.scanner.tracker.Point

/**
 * Latency compensation: the quads describe the scene as of [MotionHint.validAtMs], but they are drawn later
 * (analysis delivery, compositor, display scan-out). Shifting them by `velocity * (age + lead)` puts the outline
 * where the code is *now*, which is what makes it look glued on instead of trailing behind.
 */
object Prediction {
    /** Stale hints (e.g. analysis stalled) must not fling outlines around. */
    const val MAX_AGE_MS = 400L

    /** Never look further ahead than this in total, whatever the lead setting. */
    const val MAX_LOOKAHEAD_MS = 250f

    /** @return the (dx, dy) shift in viewfinder px to add to quads at [nowMs]; (0, 0) when disabled or stale. */
    fun shift(hint: MotionHint, nowMs: Long, leadMs: Int, enabled: Boolean): Pair<Float, Float> {
        if (!enabled || hint.validAtMs <= 0L) return 0f to 0f
        val age = nowMs - hint.validAtMs
        if (age < 0 || age > MAX_AGE_MS) return 0f to 0f
        val lookAhead = (age + leadMs).toFloat().coerceIn(0f, MAX_LOOKAHEAD_MS) / 1000f
        return hint.vx * lookAhead to hint.vy * lookAhead
    }

    fun apply(corners: List<Point>, dx: Float, dy: Float): List<Point> =
        if (dx == 0f && dy == 0f) corners else corners.map { Point(it.x + dx, it.y + dy) }
}
