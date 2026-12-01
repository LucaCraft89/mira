// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.tracker

/** Time source injected into the tracker; never use System.currentTimeMillis inside the tracker. */
fun interface Clock {
    fun nowMs(): Long
}

/** A point in view coordinates. */
data class Point(val x: Float, val y: Float)

/** One decoded code in a frame. [corners] are the 4 quad corners in view coordinates. */
data class Detection(val text: String, val format: String, val corners: List<Point>) {
    init {
        require(corners.size == 4) { "corners must contain exactly 4 points" }
    }

    internal val centroid: Point
        get() = Point(corners.map { it.x }.average().toFloat(), corners.map { it.y }.average().toFloat())
}

/** A frame of detections plus the size of the view they are expressed in (centre = size / 2). */
data class Frame(val width: Float, val height: Float, val detections: List<Detection>)

/** Thresholds from SPEC section 2. */
data class TrackerConfig(
    /** No detection for this long -> [OverlayPhase.Lost]. */
    val lostTimeoutMs: Long = 300,
    /** A dismissed (or FIDO-handed-off) text must be absent this long before it can reappear. */
    val rearmAbsenceMs: Long = 1000,
    /** Another code must be at least this fraction closer to the centre than the docked one to take the dock. */
    val hysteresisFraction: Float = 0.2f,
    /**
     * A code whose motion is still being tracked (see [ScannerTracker.onMotion] `trusted`) keeps its outline this long
     * after its last decode, so a phone swung too fast to decode through does not lose the overlay.
     */
    val coastMs: Long = 1200,
)

enum class OverlayPhase { Idle, Tracking, Multiple, Lost, Dismissed }

/** [id] is the code text (identical texts in one frame are merged). */
data class OverlayItem(
    val id: String,
    val text: String,
    val format: String,
    val corners: List<Point>,
    val isDocked: Boolean,
)

data class DockedCode(val text: String, val format: String)

/**
 * One-shot events. [id] is strictly increasing, so a UI that may miss intermediate
 * StateFlow emissions can handle each event once by remembering the last id and then
 * calling [ScannerTracker.consumeEvents].
 */
sealed interface ScanEvent {
    val id: Long

    /** Dock content changed to a different text: haptic tick + save to history. */
    data class NewCode(override val id: Long, val code: DockedCode) : ScanEvent

    /** Dock replaced a non-null previous code (drive the shape-morph). Always accompanies a NewCode. */
    data class DockSwap(override val id: Long, val from: DockedCode, val to: DockedCode) : ScanEvent

    /** FIDO payload: fire ACTION_VIEW; never docked, never stored. */
    data class FidoHandoff(override val id: Long, val text: String) : ScanEvent
}

/** Immutable UI state. [events] holds unconsumed one-shot events only. */
data class TrackerState(
    val phase: OverlayPhase = OverlayPhase.Idle,
    val overlays: List<OverlayItem> = emptyList(),
    val docked: DockedCode? = null,
    val events: List<ScanEvent> = emptyList(),
    /** Camera velocity when the overlay corners were valid; lets the UI extrapolate to display time. */
    val motion: io.github.lucacraft89.mira.core.scanner.debug.MotionHint = io.github.lucacraft89.mira.core.scanner.debug.MotionHint.NONE,
)
