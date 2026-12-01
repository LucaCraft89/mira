// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.Point
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointInQuadTest {
    private val quad = listOf(Point(0f, 0f), Point(100f, 10f), Point(90f, 110f), Point(-5f, 100f))

    @Test fun insideAndOutside() {
        assertTrue(pointInQuad(quad, 50f, 50f))
        assertFalse(pointInQuad(quad, 150f, 50f))
        assertFalse(pointInQuad(quad, 50f, 200f))
        assertFalse(pointInQuad(quad, -50f, -50f))
    }

    @Test fun rotatedQuad() {
        val diamond = listOf(Point(50f, 0f), Point(100f, 50f), Point(50f, 100f), Point(0f, 50f))
        assertTrue(pointInQuad(diamond, 50f, 50f))
        assertFalse(pointInQuad(diamond, 5f, 5f)) // inside the bounding box, outside the diamond
    }
}
