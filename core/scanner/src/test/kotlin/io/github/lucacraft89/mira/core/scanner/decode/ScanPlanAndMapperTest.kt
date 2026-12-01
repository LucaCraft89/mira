// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanPlanAndMapperTest {
    @Test fun planAlternatesPlainAndInvertAndRotatesOnlyEveryFourth() {
        val plan = ScanPlan()
        assertFalse(plan.passFor(0).tryInvert)
        assertTrue(plan.passFor(1).tryInvert)
        assertFalse(plan.passFor(2).tryInvert)
        assertTrue(plan.passFor(3).tryRotate && plan.passFor(3).tryInvert)
        assertEquals((0L..11L).count { plan.passFor(it).tryRotate }, 3)
        assertEquals(plan.passFor(1), plan.passFor(1 + 4L * 7))
        assertTrue((0L..7L).all { plan.passFor(it).tryDownscale })
    }

    @Test fun rotatedSizeSwapsOnlyForQuarterTurns() {
        assertEquals(1080 to 1920, PositionMapper.rotatedSize(1920, 1080, 90))
        assertEquals(1080 to 1920, PositionMapper.rotatedSize(1920, 1080, 270))
        assertEquals(1920 to 1080, PositionMapper.rotatedSize(1920, 1080, 0))
        assertEquals(1920 to 1080, PositionMapper.rotatedSize(1920, 1080, 180))
    }

    @Test fun cornersScaleFromUprightCropToView() {
        // Crop 1920x1080, rotated 90 => upright 1080x1920; view is 540x960 (exactly half).
        val corners = listOf(Point(100f, 200f), Point(300f, 200f), Point(300f, 400f), Point(100f, 400f))
        val mapped = PositionMapper.toViewCorners(corners, 1920, 1080, 90, 540f, 960f)
        assertEquals(Point(50f, 100f), mapped[0])
        assertEquals(Point(150f, 200f), mapped[2])
    }

    @Test fun sizeFractionIsSqrtOfAreaOverShortEdge() {
        val square = listOf(Point(0f, 0f), Point(200f, 0f), Point(200f, 200f), Point(0f, 200f))
        assertEquals(0.2f, PositionMapper.sizeFraction(square, 1080, 1000), 1e-4f)
    }

    @Test fun degenerateInputIsSafe() {
        assertEquals(0f, PositionMapper.sizeFraction(emptyList(), 100, 100), 0f)
        assertEquals(0f, PositionMapper.longestEdge(emptyList()), 0f)
    }
}
