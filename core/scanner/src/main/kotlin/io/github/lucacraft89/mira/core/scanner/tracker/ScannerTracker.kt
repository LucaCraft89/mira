// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.tracker

import kotlin.math.hypot

/**
 * Pure overlay state machine (SPEC section 2). Not an Android type; wrap [state] in a
 * MutableStateFlow in the UI layer. Call [onFrame] for every analysed frame (also with empty
 * detections) and [onTick] periodically so Lost / re-arm are evaluated when no frames arrive.
 * Synchronised, so safe to call from analysis and UI threads.
 */
class ScannerTracker(
    private val clock: Clock,
    private val config: TrackerConfig = TrackerConfig(),
    /** Payloads that must bypass the dock and be handed off. Keeps parsing decoupled. */
    private val isHandoff: (String) -> Boolean = { it.startsWith("FIDO:/") },
) {
    private var current = TrackerState()
    private var nextEventId = 1L

    /** One entry per code on screen; each expires on its own [TrackerConfig.lostTimeoutMs] after it was last decoded. */
    private class Track(var detection: Detection, var lastSeenMs: Long) {
        /** Last time trusted motion (vision or gyro) moved this track. */
        var lastMotionMs: Long = Long.MIN_VALUE / 2
    }

    private val tracks = LinkedHashMap<String, Track>()
    private val visible: List<Detection> get() = tracks.values.map { it.detection }
    private var lastDetectionMs = 0L
    private var pinnedText: String? = null

    /** Dismissed text -> last time it was seen (or the dismiss time); waits for rearmAbsenceMs of absence. */
    private val suppressed = HashMap<String, Long>()

    /** Handed-off text -> last time seen; an event fires once per presence. */
    private val handoffSeen = HashMap<String, Long>()

    val state: TrackerState @Synchronized get() = current

    @Synchronized
    fun onFrame(frame: Frame): TrackerState {
        val now = clock.nowMs()
        val newEvents = ArrayList<ScanEvent>()

        val candidates = LinkedHashMap<String, Detection>()
        for (d in frame.detections) {
            if (isHandoff(d.text)) {
                val last = handoffSeen[d.text]
                if (last == null || now - last >= config.rearmAbsenceMs) {
                    newEvents += ScanEvent.FidoHandoff(nextEventId++, d.text)
                }
                handoffSeen[d.text] = now
                continue
            }
            val sup = suppressed[d.text]
            if (sup != null) {
                if (now - sup >= config.rearmAbsenceMs) {
                    suppressed.remove(d.text)
                } else {
                    suppressed[d.text] = now
                    continue
                }
            }
            candidates.putIfAbsent(d.text, d)
        }

        if (candidates.isNotEmpty()) {
            lastDetectionMs = now
            for (d in candidates.values) {
                val t = tracks[d.text]
                if (t == null) tracks[d.text] = Track(d, now) else { t.detection = d; t.lastSeenMs = now }
            }
            expireVisible(now)
            updateDock(frame, now, newEvents)
        } else {
            expireVisible(now)
        }
        return publish(now, newEvents)
    }

    /**
     * Dead-reckoned positions for codes that are already tracked (motion tracking between decodes).
     * Only moves outlines: it never refreshes a code's last-seen time, so Lost still follows real decodes,
     * and it never raises events. Unknown ids are ignored.
     */
    @Synchronized
    fun onMotion(
        corners: Map<String, List<Point>>,
        hint: io.github.lucacraft89.mira.core.scanner.debug.MotionHint = current.motion,
        /** True when the motion estimate is reliable: the outline may then outlive missing decodes (coasting). */
        trusted: Boolean = false,
    ): TrackerState {
        var changed = hint != current.motion
        val now = clock.nowMs()
        for ((id, c) in corners) {
            val t = tracks[id] ?: continue
            if (c.size != 4) continue
            t.detection = t.detection.copy(corners = c)
            if (trusted) t.lastMotionMs = now
            changed = true
        }
        if (!changed) return current
        current = current.copy(motion = hint)
        return publish(clock.nowMs(), emptyList())
    }

    /** Re-evaluate time-based transitions without a new frame. */
    @Synchronized
    fun onTick(): TrackerState {
        val now = clock.nowMs()
        expireVisible(now)
        return publish(now, emptyList())
    }

    /** User tapped the label of overlay [id]: pin it to the dock. Ignored if not currently visible. */
    @Synchronized
    fun onLabelTapped(id: String): TrackerState {
        val target = tracks[id]?.detection ?: return current
        pinnedText = target.text
        val events = ArrayList<ScanEvent>()
        dockTo(target, events)
        return publish(clock.nowMs(), events)
    }

    /** User pressed dismiss: clear the dock; the same text re-arms after >= rearmAbsenceMs of absence. */
    @Synchronized
    fun onDismiss(): TrackerState {
        val docked = current.docked ?: return current
        suppressed[docked.text] = lastDetectionMs
        tracks.remove(docked.text)
        pinnedText = null
        current = current.copy(docked = null)
        return publish(clock.nowMs(), emptyList())
    }

    /** Drop events with id <= [upToId] after the UI handled them. */
    @Synchronized
    fun consumeEvents(upToId: Long): TrackerState {
        current = current.copy(events = current.events.filter { it.id > upToId })
        return current
    }

    private fun expireVisible(now: Long) {
        tracks.values.removeAll {
            val coasting = now - it.lastMotionMs <= COAST_FRESH_MS
            now - it.lastSeenMs >= (if (coasting) config.coastMs else config.lostTimeoutMs)
        }
        if (tracks.isEmpty()) pinnedText = null
    }

    private fun updateDock(frame: Frame, now: Long, events: MutableList<ScanEvent>) {
        if (pinnedText != null && visible.none { it.text == pinnedText }) pinnedText = null
        val cx = frame.width / 2.0
        val cy = frame.height / 2.0
        fun dist(d: Detection) = d.centroid.let { hypot(it.x - cx, it.y - cy) }

        // Only codes decoded in this very frame may take the dock; lingering (recently seen) ones may keep it.
        val fresh = tracks.values.filter { it.lastSeenMs == now }.map { it.detection }
        val best = fresh.minBy { dist(it) }
        // Crosshair rule: a code under the screen centre wins at once (no hysteresis), so aiming works as the
        // crosshair suggests. With several under it, the one whose centre is nearest wins.
        val underCrosshair = fresh.filter { containsPoint(it.corners, cx, cy) }.minByOrNull { dist(it) }
        val docked = current.docked
        val dockedVisible = docked?.let { dk -> visible.firstOrNull { it.text == dk.text } }
        val target = when {
            dockedVisible != null && pinnedText == dockedVisible.text -> dockedVisible
            underCrosshair != null -> underCrosshair
            dockedVisible == null -> best
            best.text != dockedVisible.text &&
                dist(best) <= dist(dockedVisible) * (1.0 - config.hysteresisFraction) + 1e-6 -> best
            else -> dockedVisible
        }
        dockTo(target, events)
    }

    private fun dockTo(target: Detection, events: MutableList<ScanEvent>) {
        val old = current.docked
        if (old != null && old.text == target.text) return
        val new = DockedCode(target.text, target.format)
        events += ScanEvent.NewCode(nextEventId++, new)
        if (old != null) events += ScanEvent.DockSwap(nextEventId++, old, new)
        current = current.copy(docked = new)
    }

    private fun publish(now: Long, newEvents: List<ScanEvent>): TrackerState {
        suppressed.values.removeAll { now - it >= config.rearmAbsenceMs }
        handoffSeen.values.removeAll { now - it >= config.rearmAbsenceMs }
        val docked = current.docked
        val overlays = visible.map {
            OverlayItem(it.text, it.text, it.format, it.corners, isDocked = it.text == docked?.text)
        }
        val phase = when {
            overlays.size > 1 -> OverlayPhase.Multiple
            overlays.size == 1 -> OverlayPhase.Tracking
            docked != null -> OverlayPhase.Lost
            suppressed.isNotEmpty() -> OverlayPhase.Dismissed
            else -> OverlayPhase.Idle
        }
        current = current.copy(phase = phase, overlays = overlays, events = current.events + newEvents)
        return current
    }

    /** Ray-casting point-in-polygon for the (convex) code quad. */
    private fun containsPoint(c: List<Point>, px: Double, py: Double): Boolean {
        var inside = false
        var j = c.size - 1
        for (i in c.indices) {
            val xi = c[i].x.toDouble(); val yi = c[i].y.toDouble()
            val xj = c[j].x.toDouble(); val yj = c[j].y.toDouble()
            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    private companion object {
        /** Motion counts as 'current' this long after the last trusted update. */
        const val COAST_FRESH_MS = 150L
    }
}
