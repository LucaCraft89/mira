// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeDismissPolicyTest {
    private val dist = 200f
    private val vel = 2000f

    @Test fun farEnoughDismissesRegardlessOfSpeed() {
        assertTrue(SwipeDismissPolicy.shouldDismiss(200f, 0f, dist, vel))
        assertTrue(SwipeDismissPolicy.shouldDismiss(450f, 10f, dist, vel))
    }

    @Test fun aFastFlingDismissesEvenWhenShort() {
        assertTrue(SwipeDismissPolicy.shouldDismiss(30f, 2500f, dist, vel))
    }

    @Test fun shortSlowDragSpringsBack() {
        assertFalse(SwipeDismissPolicy.shouldDismiss(80f, 300f, dist, vel))
        assertFalse(SwipeDismissPolicy.shouldDismiss(0f, 5000f, dist, vel)) // no movement, no dismiss
    }

    @Test fun progressIsClampedAndScaled() {
        assertEquals(0f, SwipeDismissPolicy.progress(0f, dist))
        assertEquals(0.5f, SwipeDismissPolicy.progress(200f, dist))
        assertEquals(1f, SwipeDismissPolicy.progress(5000f, dist))
        assertEquals(0f, SwipeDismissPolicy.progress(50f, 0f))
    }
}
