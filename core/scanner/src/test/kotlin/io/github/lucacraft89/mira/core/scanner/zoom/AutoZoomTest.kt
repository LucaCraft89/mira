// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.zoom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoZoomTest {
    private val cfg = AutoZoomConfig()

    @Test fun smallCodeMustStaySmallBeforeZoomingIn() {
        val z = AutoZoom(cfg)
        assertNull(z.update(0, 0.05f, 1f, 1f, 8f))
        assertNull(z.update(300, 0.05f, 1f, 1f, 8f))
        val next = z.update(400, 0.05f, 1f, 1f, 8f)
        assertNotNull(next)
        assertTrue(next!! > 1f && next <= cfg.maxStep)
    }

    @Test fun normalSizedCodeNeverTriggersZoom() {
        val z = AutoZoom(cfg)
        for (t in 0..3000 step 100) assertNull(z.update(t.toLong(), 0.3f, 1f, 1f, 8f))
    }

    @Test fun userZoomHoldsOffAutoZoom() {
        val z = AutoZoom(cfg)
        z.onUserZoom(0)
        for (t in 0..3900 step 100) assertNull(z.update(t.toLong(), 0.05f, 1f, 1f, 8f))
        // after the hold expires the sustain timer starts and we eventually zoom
        assertNull(z.update(4000, 0.05f, 1f, 1f, 8f))
        assertNotNull(z.update(4400, 0.05f, 1f, 1f, 8f))
    }

    @Test fun cooldownPreventsOscillation() {
        val z = AutoZoom(cfg)
        z.update(0, 0.05f, 1f, 1f, 8f)
        val first = z.update(400, 0.05f, 1f, 1f, 8f)!!
        assertNull(z.update(500, 0.05f, first, 1f, 8f))
        assertNull(z.update(1000, 0.05f, first, 1f, 8f)) // sustain timer restarted after change
    }

    @Test fun neverExceedsCapOrDeviceMax() {
        val z = AutoZoom(cfg)
        z.update(0, 0.02f, 4.5f, 1f, 3f)
        assertEquals(3f, z.update(400, 0.02f, 2.9f, 1f, 3f)!!, 1e-4f)
        assertNull(z.update(5000, 0.02f, 3f, 1f, 3f))
    }

    @Test fun zoomsBackOutWhenCodeBecomesHugeAndRestoresBaseAfterAbsence() {
        val z = AutoZoom(cfg)
        z.update(0, 0.05f, 1f, 1f, 8f)
        val zoomed = z.update(400, 0.05f, 1f, 1f, 8f)!!
        val out = z.update(1200, 0.8f, zoomed, 1f, 8f)
        assertNotNull(out)
        assertTrue(out!! < zoomed)
        z.update(1300, 0.2f, out, 1f, 8f) // seen
        assertNull(z.update(2000, null, out, 1f, 8f))
        val reset = z.update(4000, null, out, 1f, 8f)
        assertEquals(1f, reset ?: 1f, 1e-4f)
    }
}
