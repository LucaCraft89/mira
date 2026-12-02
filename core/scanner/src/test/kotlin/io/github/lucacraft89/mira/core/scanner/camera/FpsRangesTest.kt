// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.camera

import io.github.lucacraft89.mira.core.scanner.decode.FpsRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FpsRangesTest {
    private val ranges = listOf(15 to 30, 30 to 30, 15 to 60, 30 to 60, 60 to 60, 120 to 120)

    @Test fun thirtyPinsTheTightestRangeInsteadOfTheWideDefault() {
        // A Pixel-like list: without pinning, auto exposure may sit anywhere in 15-30.
        assertEquals(30 to 30, FpsRanges.choose(30, listOf(15 to 30, 24 to 30, 30 to 30, 15 to 60)))
        assertEquals(24 to 30, FpsRanges.choose(30, listOf(15 to 30, 24 to 30)))
        assertEquals(30 to 30, FpsRanges.choose(30, listOf(30 to 30, 30 to 60)))
        assertNull(FpsRanges.choose(30, emptyList()))
    }

    @Test fun sixtyPicksTheTightestRangeReachingIt() {
        assertEquals(60 to 60, FpsRanges.choose(60, ranges))
        assertEquals(30 to 60, FpsRanges.choose(60, listOf(15 to 30, 15 to 60, 30 to 60)))
    }

    @Test fun unsupportedTargetsGiveNull() {
        assertNull(FpsRanges.choose(60, listOf(15 to 30, 30 to 30)))
        assertNull(FpsRanges.choose(60, emptyList()))
    }

    @Test fun describesRanges() {
        assertEquals("60-60", FpsRanges.describe(60 to 60))
        assertEquals("default", FpsRanges.describe(null))
    }
}
