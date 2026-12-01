// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.tracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannerTrackerTest {
    private class FakeClock(var now: Long = 0) : Clock {
        override fun nowMs() = now
    }

    private val clock = FakeClock()
    private val tracker = ScannerTracker(clock)

    private fun det(text: String, cx: Float, cy: Float) = Detection(
        text, "QR",
        listOf(Point(cx - 5, cy - 5), Point(cx + 5, cy - 5), Point(cx + 5, cy + 5), Point(cx - 5, cy + 5)),
    )

    /** View 1000x1000, centre (500,500). */
    private fun frame(vararg d: Detection) = Frame(1000f, 1000f, d.toList())

    private fun at(ms: Long, vararg d: Detection): TrackerState {
        clock.now = ms
        return tracker.onFrame(frame(*d))
    }

    private fun TrackerState.newCodes() = events.filterIsInstance<ScanEvent.NewCode>().map { it.code.text }

    @Test fun startsIdle() {
        assertEquals(TrackerState(), tracker.state)
    }

    @Test fun firstDetectionDocksAndEmitsNewCode() {
        val s = at(0, det("A", 500f, 500f))
        assertEquals(OverlayPhase.Tracking, s.phase)
        assertEquals("A", s.docked?.text)
        assertEquals(listOf("A"), s.newCodes())
        assertEquals(listOf(OverlayItem("A", "A", "QR", s.overlays[0].corners, true)), s.overlays)
        assertTrue(s.events.none { it is ScanEvent.DockSwap })
    }

    @Test fun sameCodeEmitsNothingMore() {
        at(0, det("A", 500f, 500f))
        tracker.consumeEvents(Long.MAX_VALUE)
        val s = at(33, det("A", 510f, 500f))
        assertTrue(s.events.isEmpty())
        assertEquals(OverlayPhase.Tracking, s.phase)
    }

    @Test fun lostAfter300msDockStays() {
        at(0, det("A", 500f, 500f))
        assertEquals(OverlayPhase.Tracking, at(299).phase)
        val s = at(300)
        assertEquals(OverlayPhase.Lost, s.phase)
        assertTrue(s.overlays.isEmpty())
        assertEquals("A", s.docked?.text)
    }

    @Test fun lostIsEvaluatedByTickWithoutFrames() {
        at(0, det("A", 500f, 500f))
        clock.now = 299
        assertEquals(OverlayPhase.Tracking, tracker.onTick().phase)
        clock.now = 300
        assertEquals(OverlayPhase.Lost, tracker.onTick().phase)
    }

    @Test fun lostThenSameCodeReturnsWithoutEvent() {
        at(0, det("A", 500f, 500f))
        tracker.consumeEvents(Long.MAX_VALUE)
        at(400)
        val s = at(500, det("A", 500f, 500f))
        assertEquals(OverlayPhase.Tracking, s.phase)
        assertTrue(s.events.isEmpty())
    }

    @Test fun lostThenDifferentCodeEmitsNewCodeAndSwap() {
        at(0, det("A", 500f, 500f))
        at(400)
        val s = at(500, det("B", 500f, 500f))
        assertEquals("B", s.docked?.text)
        assertEquals(listOf("A", "B"), s.newCodes())
        val swap = s.events.filterIsInstance<ScanEvent.DockSwap>().single()
        assertEquals("A", swap.from.text)
        assertEquals("B", swap.to.text)
    }

    @Test fun aThenBThenAIsThreeNewScans() {
        at(0, det("A", 500f, 500f))
        at(33, det("B", 500f, 500f))
        val s = at(66, det("A", 500f, 500f))
        assertEquals(listOf("A", "B", "A"), s.newCodes())
    }

    @Test fun eventsAreConsumedAndIdsIncrease() {
        val s = at(0, det("A", 500f, 500f))
        val id = s.events.last().id
        val s2 = tracker.consumeEvents(id)
        assertTrue(s2.events.isEmpty())
        val s3 = at(33, det("B", 500f, 500f))
        assertTrue(s3.events.all { it.id > id })
    }

    @Test fun multipleCodesClosestToCentreDocks() {
        val s = at(0, det("far", 100f, 100f), det("near", 480f, 520f))
        assertEquals(OverlayPhase.Multiple, s.phase)
        assertEquals(2, s.overlays.size)
        assertEquals("near", s.docked?.text)
        assertEquals(listOf("near"), s.overlays.filter { it.isDocked }.map { it.id })
    }

    @Test fun hysteresisNeedsTwentyPercentCloser() {
        // Docked A at distance 100 from centre.
        at(0, det("A", 600f, 500f), det("B", 500f, 800f))
        assertEquals("A", tracker.state.docked?.text)
        // B at 85 (15% closer): no switch.
        var s = at(33, det("A", 600f, 500f), det("B", 585f, 500f))
        assertEquals("A", s.docked?.text)
        // B at exactly 80 (20% closer): switch.
        s = at(66, det("A", 600f, 500f), det("B", 580f, 500f))
        assertEquals("B", s.docked?.text)
        assertEquals(listOf("B"), s.newCodes().takeLast(1))
    }

    @Test fun hysteresisJustShortOfThresholdDoesNotSwitch() {
        at(0, det("A", 600f, 500f))
        val s = at(33, det("A", 600f, 500f), det("B", 581f, 500f)) // 81 vs 100: only 19% closer
        assertEquals("A", s.docked?.text)
    }

    @Test fun tapPinsLabelToDockAndHoldsAgainstCloserCode() {
        at(0, det("A", 520f, 500f), det("B", 700f, 500f))
        assertEquals("A", tracker.state.docked?.text)
        val s = tracker.onLabelTapped("B")
        assertEquals("B", s.docked?.text)
        assertEquals(listOf("A", "B"), s.newCodes())
        // A is much closer, but B is pinned.
        val s2 = at(33, det("A", 500f, 500f), det("B", 700f, 500f))
        assertEquals("B", s2.docked?.text)
        assertEquals(listOf("B"), s2.overlays.filter { it.isDocked }.map { it.id })
    }

    @Test fun pinClearsWhenPinnedCodeLeavesThenNormalSelectionResumes() {
        at(0, det("A", 520f, 500f), det("B", 700f, 500f))
        tracker.onLabelTapped("B")
        at(33, det("A", 520f, 500f)) // B briefly missed: still tracked, so the pin holds
        assertEquals("B", tracker.state.docked?.text)
        at(400, det("A", 520f, 500f)) // B gone for good: pin released, normal selection resumes
        assertEquals("A", tracker.state.docked?.text)
    }

    @Test fun tapOnUnknownIdIsIgnored() {
        at(0, det("A", 500f, 500f))
        val before = tracker.state
        assertEquals(before, tracker.onLabelTapped("nope"))
    }

    @Test fun dismissClearsDockAndSuppressesWhileVisible() {
        at(0, det("A", 500f, 500f))
        tracker.consumeEvents(Long.MAX_VALUE)
        clock.now = 10
        var s = tracker.onDismiss()
        assertNull(s.docked)
        assertEquals(OverlayPhase.Dismissed, s.phase)
        s = at(33, det("A", 500f, 500f))
        assertNull(s.docked)
        assertTrue(s.overlays.isEmpty())
        assertTrue(s.events.isEmpty())
    }

    @Test fun dismissedCodeStaysSuppressedAt999msAbsence() {
        at(0, det("A", 500f, 500f))
        tracker.consumeEvents(Long.MAX_VALUE)
        tracker.onDismiss()
        val s = at(999, det("A", 500f, 500f))
        assertNull(s.docked)
        assertEquals(OverlayPhase.Dismissed, s.phase)
        assertTrue(s.events.isEmpty())
    }

    @Test fun dismissedCodeRearmsAt1000msAbsence() {
        at(0, det("A", 500f, 500f))
        tracker.consumeEvents(Long.MAX_VALUE)
        tracker.onDismiss()
        val s = at(1000, det("A", 500f, 500f))
        assertEquals("A", s.docked?.text)
        assertEquals(listOf("A"), s.newCodes())
    }

    @Test fun dismissedBecomesIdleAfterRearmWindow() {
        at(0, det("A", 500f, 500f))
        tracker.onDismiss()
        clock.now = 999
        assertEquals(OverlayPhase.Dismissed, tracker.onTick().phase)
        clock.now = 1000
        assertEquals(OverlayPhase.Idle, tracker.onTick().phase)
    }

    @Test fun otherCodeDocksWhileDismissedCodeSuppressed() {
        at(0, det("A", 500f, 500f))
        tracker.onDismiss()
        val s = at(50, det("A", 500f, 500f), det("B", 700f, 700f))
        assertEquals("B", s.docked?.text)
        assertEquals(listOf("B"), s.overlays.map { it.id })
    }

    @Test fun fidoNeverDockedOrStoredAndHandedOffOnce() {
        val s = at(0, det("FIDO:/1234", 500f, 500f))
        assertNull(s.docked)
        assertTrue(s.overlays.isEmpty())
        assertEquals(OverlayPhase.Idle, s.phase)
        assertEquals(listOf("FIDO:/1234"), s.events.filterIsInstance<ScanEvent.FidoHandoff>().map { it.text })
        assertTrue(s.newCodes().isEmpty())
        val s2 = at(33, det("FIDO:/1234", 500f, 500f))
        assertEquals(1, s2.events.size) // still only the first
        // Gone for >= 1s, then again: new handoff.
        at(2000)
        val s3 = at(2500, det("FIDO:/1234", 500f, 500f))
        assertEquals(2, s3.events.filterIsInstance<ScanEvent.FidoHandoff>().size)
    }

    @Test fun fidoDoesNotDisturbExistingDock() {
        at(0, det("A", 500f, 500f))
        val s = at(33, det("A", 500f, 500f), det("FIDO:/x", 500f, 500f))
        assertEquals("A", s.docked?.text)
        assertEquals(listOf("A"), s.overlays.map { it.id })
    }

    @Test fun customHandoffPredicate() {
        val t = ScannerTracker(clock, isHandoff = { it.startsWith("pk:") })
        val s = t.onFrame(frame(det("pk:1", 500f, 500f), det("FIDO:/1", 400f, 400f)))
        assertEquals("FIDO:/1", s.docked?.text)
        assertEquals(1, s.events.filterIsInstance<ScanEvent.FidoHandoff>().size)
    }

    @Test fun configIsOverridable() {
        val t = ScannerTracker(clock, TrackerConfig(lostTimeoutMs = 100))
        clock.now = 0
        t.onFrame(frame(det("A", 500f, 500f)))
        clock.now = 100
        assertEquals(OverlayPhase.Lost, t.onFrame(frame()).phase)
    }

    @Test fun aCodeMissedForOneFrameStaysOnScreenUntilItsOwnTimeout() {
        at(0, det("A", 400f, 500f), det("B", 600f, 500f))
        val s = at(33, det("A", 400f, 500f)) // B not decoded this frame
        assertEquals(setOf("A", "B"), s.overlays.map { it.id }.toSet())
        val s2 = at(400, det("A", 400f, 500f))
        assertEquals(listOf("A"), s2.overlays.map { it.id })
    }

    @Test fun motionMovesOutlinesButNeverRefreshesLastSeenOrRaisesEvents() {
        at(0, det("A", 500f, 500f))
        tracker.consumeEvents(Long.MAX_VALUE)
        val moved = listOf(Point(100f, 100f), Point(110f, 100f), Point(110f, 110f), Point(100f, 110f))
        clock.now = 200
        val s = tracker.onMotion(mapOf("A" to moved, "ghost" to moved))
        assertEquals(moved, s.overlays.single().corners)
        assertTrue(s.events.isEmpty())
        clock.now = 300 // 300 ms after the last real decode: motion did not keep it alive
        assertTrue(tracker.onTick().overlays.isEmpty())
    }

    @Test fun codeUnderCrosshairWinsTheDockWithoutHysteresis() {
        at(0, det("A", 650f, 500f), det("B", 800f, 500f)) // A docked (closer to centre, none under crosshair)
        assertEquals("A", tracker.state.docked?.text)
        // B is much bigger and now covers the centre; A is only slightly further away.
        val big = Detection("B", "QR", listOf(Point(450f, 450f), Point(900f, 450f), Point(900f, 550f), Point(450f, 550f)))
        val s = at(33, det("A", 600f, 500f), big)
        assertEquals("B", s.docked?.text)
    }

    @Test fun pinnedCodeStillBeatsTheCrosshair() {
        at(0, det("A", 700f, 500f), det("B", 500f, 500f))
        tracker.onLabelTapped("A")
        val s = at(33, det("A", 700f, 500f), det("B", 500f, 500f))
        assertEquals("A", s.docked?.text)
    }

    private val quad = listOf(Point(495f, 495f), Point(505f, 495f), Point(505f, 505f), Point(495f, 505f))

    @Test fun trustedMotionKeepsAnOutlineAliveWhileDecodesFail() {
        at(0, det("A", 500f, 500f))
        // A fast swing: no decodes, but vision/gyro keep tracking every 33 ms.
        for (t in 33..900 step 33) {
            clock.now = t.toLong()
            tracker.onMotion(mapOf("A" to quad), trusted = true)
        }
        clock.now = 930
        assertEquals(listOf("A"), tracker.onTick().overlays.map { it.id }) // 930 ms > 300 ms lost timeout, still shown
        assertEquals("A", tracker.state.docked?.text)
    }

    @Test fun coastingEndsAtTheCoastLimitEvenWithTrustedMotion() {
        at(0, det("A", 500f, 500f))
        for (t in 33..1500 step 33) {
            clock.now = t.toLong()
            tracker.onMotion(mapOf("A" to quad), trusted = true)
        }
        clock.now = 1520
        assertTrue(tracker.onTick().overlays.isEmpty())
        assertEquals("A", tracker.state.docked?.text) // the dock stays, as for any Lost
        assertEquals(OverlayPhase.Lost, tracker.state.phase)
    }

    @Test fun untrustedMotionDoesNotKeepOutlinesAlive() {
        at(0, det("A", 500f, 500f))
        for (t in 33..300 step 33) {
            clock.now = t.toLong()
            tracker.onMotion(mapOf("A" to quad), trusted = false)
        }
        clock.now = 330
        assertTrue(tracker.onTick().overlays.isEmpty())
    }

    @Test fun coastingStopsOnceTrustedMotionStops() {
        at(0, det("A", 500f, 500f))
        clock.now = 100
        tracker.onMotion(mapOf("A" to quad), trusted = true)
        clock.now = 400 // 300 ms after the last trusted update and the last decode
        assertTrue(tracker.onTick().overlays.isEmpty())
    }
}
