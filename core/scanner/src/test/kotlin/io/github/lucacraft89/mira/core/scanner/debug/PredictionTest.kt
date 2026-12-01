// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.motion.Prediction
import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Test

class PredictionTest {
    private val hint = MotionHint(validAtMs = 1000, vx = 500f, vy = -200f)

    @Test fun shiftIsVelocityTimesAgePlusLead() {
        val (dx, dy) = Prediction.shift(hint, nowMs = 1060, leadMs = 40, enabled = true) // 100 ms look-ahead
        assertEquals(50f, dx, 1e-3f)
        assertEquals(-20f, dy, 1e-3f)
    }

    @Test fun disabledOrUnknownGivesNoShift() {
        assertEquals(0f to 0f, Prediction.shift(hint, 1060, 40, enabled = false))
        assertEquals(0f to 0f, Prediction.shift(MotionHint.NONE, 1060, 40, enabled = true))
    }

    @Test fun staleHintsAreIgnored() {
        assertEquals(0f to 0f, Prediction.shift(hint, 1000 + Prediction.MAX_AGE_MS + 1, 40, true))
        assertEquals(0f to 0f, Prediction.shift(hint, 900, 40, true)) // from the future: clock mismatch
    }

    @Test fun lookAheadIsCapped() {
        val (dx, _) = Prediction.shift(hint, 1000, leadMs = 10_000, enabled = true)
        assertEquals(500f * Prediction.MAX_LOOKAHEAD_MS / 1000f, dx, 1e-3f)
    }

    @Test fun applyMovesAllCornersAndSkipsZero() {
        val q = listOf(Point(0f, 0f), Point(1f, 0f), Point(1f, 1f), Point(0f, 1f))
        assertEquals(Point(5f, -2f), Prediction.apply(q, 5f, -2f)[0])
        assertEquals(q, Prediction.apply(q, 0f, 0f))
    }
}
