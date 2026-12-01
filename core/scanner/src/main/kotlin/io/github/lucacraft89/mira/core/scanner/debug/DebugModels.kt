package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.tracker.Point

/**
 * Live-tunable knobs of the tracking pipeline. Exposed in the debug overlay so behaviour can be A/B tested on a
 * device without rebuilding. Defaults are the shipping behaviour.
 */
data class TrackingTuning(
    /** Show the debug overlay (stats, sparklines, raw/reckoned quads, controls). */
    val debugEnabled: Boolean = false,
    /** Per-frame motion estimation + dead reckoning between decodes. Off = outlines only move on decodes. */
    val motionTracking: Boolean = true,
    /** Extrapolate outlines forward by frame age + [leadMs] using the measured camera velocity. */
    val prediction: Boolean = true,
    /** Extra look-ahead on top of the measured frame age (display + compositor latency). */
    val leadMs: Int = 40,
    /** Stiffness of the overlay spring (higher = tighter, less smoothing). */
    val smootherOmega: Float = 45f,
    /** Height of the analysis frame (16:9). Changing it rebinds the camera. */
    val analysisHeight: Int = 1080,
) {
    companion object {
        val ANALYSIS_HEIGHTS = listOf(720, 1080, 1440)
        const val MIN_LEAD_MS = 0
        const val MAX_LEAD_MS = 200
        const val MIN_OMEGA = 10f
        const val MAX_OMEGA = 120f
    }
}

/**
 * Camera motion as seen at the moment the current quads were valid, so the UI can extrapolate to display time:
 * `shift = (vx, vy) * (now - validAtMs + lead)`. Velocities are in viewfinder px/s.
 */
data class MotionHint(
    /** SystemClock.elapsedRealtime() ms at which the quads were valid (sensor capture time when known). */
    val validAtMs: Long = 0L,
    val vx: Float = 0f,
    val vy: Float = 0f,
) {
    companion object {
        val NONE = MotionHint()
    }
}

/** Rolling series for sparklines (oldest first, at most [DebugStats.HISTORY] samples). */
data class StatsHistory(
    val fps: List<Float> = emptyList(),
    val analysisMs: List<Float> = emptyList(),
    val decodeMs: List<Float> = emptyList(),
    val frameAgeMs: List<Float> = emptyList(),
)

/** Snapshot published a few times per second while the debug overlay is enabled. */
data class DebugStats(
    val analysisFps: Float = 0f,
    val analysisMsAvg: Float = 0f,
    val analysisMsMax: Float = 0f,
    val downsampleMsAvg: Float = 0f,
    val motionMsAvg: Float = 0f,
    /** Share of frames whose motion estimate succeeded, 0..100. */
    val motionOkPercent: Float = 0f,
    val motionInliersAvg: Float = 0f,
    val motionConfidenceAvg: Float = 0f,
    val decodeMsAvg: Float = 0f,
    val decodeMsMax: Float = 0f,
    val decodesPerSecond: Float = 0f,
    /** "A8 luma", "RGBA fallback" or "pending" (self-test not finished). */
    val decodePath: String = "pending",
    /** Capture -> analyzer start, ms. Only meaningful when [frameAgeKnown]. */
    val frameAgeMsAvg: Float = 0f,
    val frameAgeKnown: Boolean = false,
    /** Capture -> decode result published, ms. */
    val decodeLatencyMsAvg: Float = 0f,
    val analysisResolution: String = "-",
    val cropAndRotation: String = "-",
    val viewSize: String = "-",
    val zoomRatio: Float = 1f,
    val lastAutoZoom: String = "-",
    val trackedCodes: Int = 0,
    val phase: String = "Idle",
    /** Smoothed global camera velocity in viewfinder px/s. */
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    /** Look-ahead currently applied by the overlay (frame age + lead), ms. */
    val appliedLeadMs: Float = 0f,
    val history: StatsHistory = StatsHistory(),
) {
    companion object {
        const val HISTORY = 90
    }
}

/**
 * Debug-only geometry in viewfinder px: where the last decode put each code (raw) versus where dead reckoning has
 * moved it since. Compare both with the drawn (predicted + smoothed) outline to see lag at a glance.
 */
data class DebugQuads(
    val raw: List<List<Point>> = emptyList(),
    val reckoned: List<List<Point>> = emptyList(),
)
