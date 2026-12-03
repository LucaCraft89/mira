// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.decode

import org.junit.Assert.assertEquals
import org.junit.Test

class AnalysisSizesTest {
    // What a Xiaomi 22101316UG offered for YUV, in a 4:3-first preference order like the one that picked 3264x2448.
    private val xiaomi = listOf(4080 to 3072, 3264 to 2448, 1920 to 1440, 1600 to 1200, 1920 to 1080, 1280 to 960, 1280 to 720, 640 to 480)

    @Test fun neverDeliversMoreThanTheCap() {
        assertEquals(listOf(1920 to 1080, 1280 to 960, 1280 to 720, 640 to 480), AnalysisSizes.filter(xiaomi, 1080))
        assertEquals(listOf(1280 to 720, 640 to 480), AnalysisSizes.filter(xiaomi, 720))
    }

    @Test fun portraitSizesAndOrderAreHandled() {
        assertEquals(listOf(720 to 1280, 1080 to 1920), AnalysisSizes.filter(listOf(720 to 1280, 1080 to 1920, 1440 to 2560), 1080))
    }

    @Test fun whenNothingFitsTheSmallestIsUsed() {
        assertEquals(listOf(3264 to 2448), AnalysisSizes.filter(listOf(4080 to 3072, 3264 to 2448), 1080))
        assertEquals(emptyList<Pair<Int, Int>>(), AnalysisSizes.filter(emptyList(), 1080))
    }
}
