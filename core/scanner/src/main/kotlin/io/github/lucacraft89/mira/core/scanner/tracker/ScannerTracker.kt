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

    private var visible: List<Detection> = emptyList()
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
            visible = candidates.values.toList()
            updateDock(frame, newEvents)
        } else {
            expireVisible(now)
        }
        return publish(now, newEvents)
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
        val target = visible.firstOrNull { it.text == id } ?: return current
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
        visible = visible.filter { it.text != docked.text }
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
        if (visible.isNotEmpty() && now - lastDetectionMs >= config.lostTimeoutMs) {
            visible = emptyList()
            pinnedText = null
        }
    }

    private fun updateDock(frame: Frame, events: MutableList<ScanEvent>) {
        if (pinnedText != null && visible.none { it.text == pinnedText }) pinnedText = null
        val cx = frame.width / 2.0
        val cy = frame.height / 2.0
        fun dist(d: Detection) = d.centroid.let { hypot(it.x - cx, it.y - cy) }

        val best = visible.minBy { dist(it) }
        val docked = current.docked
        val dockedVisible = docked?.let { dk -> visible.firstOrNull { it.text == dk.text } }
        val target = when {
            dockedVisible == null -> best
            pinnedText == dockedVisible.text -> dockedVisible
            best.text != dockedVisible.text &&
                dist(best) <= dist(dockedVisible) * (1.0 - config.hysteresisFraction.toString().toDouble()) + 1e-6 -> best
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
}
