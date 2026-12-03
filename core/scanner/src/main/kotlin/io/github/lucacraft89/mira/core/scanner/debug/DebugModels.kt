// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.tracker.Point

/**
 * Live-tunable knobs of the tracking pipeline. Exposed in the debug overlay so behaviour can be A/B tested on a
 * device without rebuilding. Defaults are the shipping behaviour.
 */
data class TrackingTuning(
    /** Show the debug overlay (stats, sparklines, raw/tracked quads, controls). */
    val debugEnabled: Boolean = false,
    /** Per-frame motion tracking between decodes. Off = outlines only move on decodes. */
    val motionTracking: Boolean = true,
    /** Compose outlines/labels: extrapolate from the analysis frame to the preview frame on screen (+ [leadMs]). */
    val prediction: Boolean = true,
    /** Extra look-ahead for the Compose layer on top of the measured analysis -> display gap. */
    val leadMs: Int = 0,
    /** Stiffness of the Compose overlay spring (higher = tighter, less smoothing). */
    val smootherOmega: Float = 90f,
    /**
     * Upper bound for the analysis stream's short edge (16:9). Enforced: the camera never delivers more, because
     * decode time grows with pixels (an uncapped 3264x2448 stream cost ~110 ms per decode). Rebinds the camera.
     */
    val analysisHeight: Int = 1080,
    /** Use the gyroscope (learned online against vision) to seed vision and to bridge frames where vision fails. */
    val inertial: Boolean = true,
    /** Draw the outlines *inside* the preview frame (CameraX OverlayEffect), matched to it by sensor timestamp. */
    val frameOverlay: Boolean = true,
    /** Camera frame rate target; 60 halves the camera pipeline delay where the device supports it. Rebinds. */
    val targetFps: Int = 30,
) {
    companion object {
        val ANALYSIS_HEIGHTS = listOf(720, 1080, 1440)
        const val MIN_LEAD_MS = 0
        const val MAX_LEAD_MS = 200
        val TARGET_FPS_OPTIONS = listOf(30, 60)
        const val MIN_OMEGA = 10f
        const val MAX_OMEGA = 120f
    }
}

/**
 * Where the overlay quads were valid and how fast the scene moved then, so the Compose layer can extrapolate to the
 * preview frame on screen: `shift = v * ((now - validAtMs) - displayAgeMs + lead)`. Velocities in viewfinder px/s.
 */
data class MotionHint(
    /** SystemClock.elapsedRealtime() ms at which the quads were valid (sensor capture time when known). */
    val validAtMs: Long = 0L,
    val vx: Float = 0f,
    val vy: Float = 0f,
    /**
     * How old the preview frame on screen is (capture -> display), ms. The preview shows the past, so outlines must
     * be extrapolated to *that* moment, not to "now" — doing the latter made the old overlay run ~300 ms ahead of
     * the image during motion.
     */
    val displayAgeMs: Float = 0f,
) {
    companion object {
        val NONE = MotionHint()
    }
}

/** Latency compensation for the Compose layer (the in-frame outline is matched by timestamp and needs none). */
object Prediction {
    /** Stale hints (e.g. analysis stalled) must not fling outlines around. */
    const val MAX_AGE_MS = 400L

    /** Never look further ahead than this in total, whatever the lead setting. */
    const val MAX_LOOKAHEAD_MS = 150f

    /** @return the (dx, dy) shift in viewfinder px to add to quads at [nowMs]; (0, 0) when disabled or stale. */
    fun shift(hint: MotionHint, nowMs: Long, leadMs: Int, enabled: Boolean): Pair<Float, Float> {
        if (!enabled || hint.validAtMs <= 0L) return 0f to 0f
        val age = nowMs - hint.validAtMs
        if (age < 0 || age > MAX_AGE_MS) return 0f to 0f
        val lookAhead = (age - hint.displayAgeMs + leadMs).coerceIn(0f, MAX_LOOKAHEAD_MS) / 1000f
        if (lookAhead == 0f) return 0f to 0f
        return hint.vx * lookAhead to hint.vy * lookAhead
    }

    fun apply(corners: List<Point>, dx: Float, dy: Float): List<Point> =
        if (dx == 0f && dy == 0f) corners else corners.map { Point(it.x + dx, it.y + dy) }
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
    /** Crop copy + downsample to the tracking image. */
    val prepMsAvg: Float = 0f,
    /** Tracking engine (global + per-code motion). */
    val motionMsAvg: Float = 0f,
    /** Share of frames moved by vision / by the gyro (vision failed) / by coasting (neither), 0..100. */
    val visionPercent: Float = 0f,
    val gyroPercent: Float = 0f,
    val coastPercent: Float = 0f,
    val inliersAvg: Float = 0f,
    val confidenceAvg: Float = 0f,
    /** Points vision tracked per frame (of ~48 grid cells). */
    val pointsAvg: Float = 0f,
    /** Why vision was not used, as a share of all tracked frames, 0..100 (see `VisionMiss`). */
    val missFewPointsPercent: Float = 0f,
    val missNoConsensusPercent: Float = 0f,
    val missLowConfidencePercent: Float = 0f,
    /** Codes currently tracked by their own motion (parallax / moved by hand). */
    val independentCodes: Int = 0,
    val decodeMsAvg: Float = 0f,
    val decodeMsMax: Float = 0f,
    val decodesPerSecond: Float = 0f,
    /** "A8 luma", "RGBA fallback" or "pending" (self-test not finished). */
    val decodePath: String = "pending",
    /** Capture -> analyzer start, ms. Only meaningful when [frameAgeKnown]. */
    val frameAgeMsAvg: Float = 0f,
    val frameAgeKnown: Boolean = false,
    /** Capture -> decode result applied, ms. */
    val decodeLatencyMsAvg: Float = 0f,
    /** Preview frame timestamp minus the newest analysed frame's, ms (negative: preview is older). */
    val previewOffsetMsAvg: Float = 0f,
    val previewOffsetKnown: Boolean = false,
    /** Look-ahead the Compose layer applies now, ms. */
    val appliedLeadMs: Float = 0f,
    val analysisResolution: String = "-",
    val trackingResolution: String = "-",
    val cropAndRotation: String = "-",
    val viewSize: String = "-",
    val zoomRatio: Float = 1f,
    val lastAutoZoom: String = "-",
    val trackedCodes: Int = 0,
    val phase: String = "Idle",
    /** Smoothed scene velocity in viewfinder px/s. */
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    /** "off", "no gyroscope", "learning" or "active". */
    val gyroState: String = "off",
    val gyroHz: Float = 0f,
    /** Learned camera-vs-gyro timestamp offset, ms. */
    val gyroLagMs: Float = 0f,
    /** Out-of-sample R² of the gyro model's prediction of image motion, per axis (1 = perfect). */
    val gyroR2X: Float = 0f,
    val gyroR2Y: Float = 0f,
    /** Re-sync error of 2D codes: drift between tracking and each fresh decode of the same frame, view px. */
    val resyncErrorPxAvg: Float = 0f,
    val resyncErrorPxMedian: Float = 0f,
    val resyncErrorPxMax: Float = 0f,
    val resyncCount: Int = 0,
    /** Same for 1D barcodes, whose decoded position wanders along the bars (kept apart so it cannot hide drift). */
    val linearResyncPxAvg: Float = 0f,
    val linearResyncCount: Int = 0,
    /** Frame rate range actually requested ("30-30", "60-60", "default"). */
    val fpsRange: String = "-",
    val history: StatsHistory = StatsHistory(),
) {
    companion object {
        const val HISTORY = 90
    }
}

/**
 * Debug-only geometry in viewfinder px: where the last decode put each code (raw, as of its own frame) versus where
 * tracking has it now. Compare both with the drawn outline to see lag at a glance.
 */
data class DebugQuads(
    val raw: List<List<Point>> = emptyList(),
    val reckoned: List<List<Point>> = emptyList(),
)
