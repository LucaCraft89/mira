// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Test

class PredictionTest {
    private val hint = MotionHint(validAtMs = 1000, vx = 500f, vy = -200f, displayAgeMs = 80f)

    @Test fun extrapolatesOnlyToThePreviewFrameOnScreenNotToNow() {
        // Quads valid at 1000; at 1100 the screen shows the frame captured at 1100 - 80 = 1020: 20 ms ahead.
        val (dx, dy) = Prediction.shift(hint, 1100, 0, true)
        assertEquals(10f, dx, 1e-4f); assertEquals(-4f, dy, 1e-4f)
        // Lead adds on top.
        assertEquals(35f, Prediction.shift(hint, 1100, 50, true).first, 1e-4f)
    }

    @Test fun neverLooksBackwards() {
        assertEquals(0f to 0f, Prediction.shift(hint, 1050, 0, true))
    }

    @Test fun disabledUnknownOrStaleGivesNoShift() {
        assertEquals(0f to 0f, Prediction.shift(hint, 1100, 0, false))
        assertEquals(0f to 0f, Prediction.shift(MotionHint.NONE, 1100, 0, true))
        assertEquals(0f to 0f, Prediction.shift(hint, 1000 + Prediction.MAX_AGE_MS + 1, 0, true))
    }

    @Test fun lookAheadIsCapped() {
        val dx = Prediction.shift(hint.copy(displayAgeMs = 0f), 1390, 200, true).first
        assertEquals(500f * Prediction.MAX_LOOKAHEAD_MS / 1000f, dx, 1e-3f)
    }

    @Test fun applyMovesAllCornersAndSkipsZero() {
        val c = listOf(Point(0f, 0f), Point(1f, 0f), Point(1f, 1f), Point(0f, 1f))
        assertEquals(c, Prediction.apply(c, 0f, 0f))
        assertEquals(Point(3f, -1f), Prediction.apply(c, 3f, -1f)[0])
    }
}
