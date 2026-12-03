// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

import io.github.lucacraft89.mira.core.scanner.track.MotionSource
import io.github.lucacraft89.mira.core.scanner.track.VisionMiss

/**
 * Collects pipeline timings and turns them into [DebugStats] snapshots. Windowed (default 2 s) so the numbers react to
 * what the user is doing now; a rolling history feeds the sparklines. Thread-safe.
 */
class StatsCollector(private val windowMs: Long = 2000, private val historySize: Int = DebugStats.HISTORY) {
    private class Analysis(
        val atMs: Long, val totalMs: Float, val prepMs: Float, val motionMs: Float, val source: MotionSource?,
        val inliers: Int, val confidence: Float, val frameAgeMs: Float?, val points: Int, val miss: VisionMiss,
    )

    private class Sample(val atMs: Long, val value: Float, val extra: Float? = null)

    private val analyses = ArrayDeque<Analysis>()
    private val decodes = ArrayDeque<Sample>() // decode ms, latency ms
    private val resyncs = ArrayDeque<Sample>()
    private val linearResyncs = ArrayDeque<Sample>()
    private val previews = ArrayDeque<Sample>()
    private val fpsHist = ArrayDeque<Float>()
    private val analysisHist = ArrayDeque<Float>()
    private val decodeHist = ArrayDeque<Float>()
    private val ageHist = ArrayDeque<Float>()

    /**
     * @param source null when motion tracking is off
     * @param points points vision tracked; [miss] why vision was not used
     */
    @Synchronized
    fun onAnalysis(
        nowMs: Long, totalMs: Float, prepMs: Float, motionMs: Float, source: MotionSource?,
        inliers: Int, confidence: Float, frameAgeMs: Float?, points: Int = 0, miss: VisionMiss = VisionMiss.None,
    ) {
        analyses.addLast(Analysis(nowMs, totalMs, prepMs, motionMs, source, inliers, confidence, frameAgeMs, points, miss))
        prune(nowMs)
    }

    @Synchronized
    fun onDecode(nowMs: Long, decodeMs: Float, latencyMs: Float?) {
        decodes.addLast(Sample(nowMs, decodeMs, latencyMs))
        prune(nowMs)
    }

    /** Tracking drift found when a fresh decode arrived, view px. [linear]: a 1D barcode (see `CodeFormats`). */
    @Synchronized
    fun onResync(nowMs: Long, px: Float, linear: Boolean = false) {
        (if (linear) linearResyncs else resyncs).addLast(Sample(nowMs, px))
        prune(nowMs)
    }

    /** A preview frame was drawn [offsetMs] after (or before, negative) the newest analysed frame. */
    @Synchronized
    fun onPreview(nowMs: Long, offsetMs: Float) {
        previews.addLast(Sample(nowMs, offsetMs))
        prune(nowMs)
    }

    @Synchronized
    fun reset() {
        analyses.clear(); decodes.clear(); resyncs.clear(); linearResyncs.clear(); previews.clear()
        fpsHist.clear(); analysisHist.clear(); decodeHist.clear(); ageHist.clear()
    }

    /** Fills the numeric fields of [base] (which carries the descriptive strings) and appends to each history. */
    @Synchronized
    fun snapshot(nowMs: Long, base: DebugStats): DebugStats {
        prune(nowMs)
        val span = spanSeconds(nowMs)
        val fps = if (analyses.size >= 2) (analyses.size - 1) / span else 0f
        val aAvg = analyses.avg { it.totalMs }
        val ages = analyses.mapNotNull { it.frameAgeMs }
        val ageAvg = if (ages.isEmpty()) 0f else ages.average().toFloat()
        val dAvg = decodes.avg { it.value }
        val tracked = analyses.filter { it.source != null }
        fun pct(s: MotionSource) = if (tracked.isEmpty()) 0f else 100f * tracked.count { it.source == s } / tracked.size
        val vision = tracked.filter { it.source == MotionSource.Vision }
        val lat = decodes.mapNotNull { it.extra }
        fun miss(m: VisionMiss) = if (tracked.isEmpty()) 0f else 100f * tracked.count { it.source != null && it.miss == m } / tracked.size
        val sortedResync = resyncs.map { it.value }.sorted()

        push(fpsHist, fps); push(analysisHist, aAvg); push(decodeHist, dAvg); push(ageHist, ageAvg)

        return base.copy(
            analysisFps = fps,
            analysisMsAvg = aAvg,
            analysisMsMax = analyses.maxOfOrNull { it.totalMs } ?: 0f,
            prepMsAvg = analyses.avg { it.prepMs },
            motionMsAvg = analyses.avg { it.motionMs },
            visionPercent = pct(MotionSource.Vision),
            gyroPercent = pct(MotionSource.Gyro),
            coastPercent = pct(MotionSource.Coast),
            inliersAvg = if (vision.isEmpty()) 0f else vision.map { it.inliers }.average().toFloat(),
            confidenceAvg = if (vision.isEmpty()) 0f else vision.map { it.confidence }.average().toFloat(),
            decodeMsAvg = dAvg,
            decodeMsMax = decodes.maxOfOrNull { it.value } ?: 0f,
            decodesPerSecond = decodes.size / span,
            frameAgeMsAvg = ageAvg,
            frameAgeKnown = ages.isNotEmpty(),
            decodeLatencyMsAvg = if (lat.isEmpty()) 0f else lat.average().toFloat(),
            previewOffsetMsAvg = previews.avg { it.value },
            previewOffsetKnown = previews.isNotEmpty(),
            pointsAvg = tracked.avg { it.points.toFloat() },
            missFewPointsPercent = miss(VisionMiss.FewPoints),
            missNoConsensusPercent = miss(VisionMiss.NoConsensus),
            missLowConfidencePercent = miss(VisionMiss.LowConfidence),
            resyncErrorPxAvg = resyncs.avg { it.value },
            resyncErrorPxMedian = if (sortedResync.isEmpty()) 0f else sortedResync[sortedResync.size / 2],
            resyncErrorPxMax = sortedResync.lastOrNull() ?: 0f,
            resyncCount = resyncs.size,
            linearResyncPxAvg = linearResyncs.avg { it.value },
            linearResyncCount = linearResyncs.size,
            history = StatsHistory(fpsHist.toList(), analysisHist.toList(), decodeHist.toList(), ageHist.toList()),
        )
    }

    private fun spanSeconds(nowMs: Long): Float {
        val first = analyses.firstOrNull()?.atMs ?: return windowMs / 1000f
        val span = if (analyses.size >= 2) analyses.last().atMs - first else minOf(windowMs, nowMs - first)
        return (span / 1000f).coerceAtLeast(0.001f)
    }

    private fun prune(nowMs: Long) {
        for (d in arrayOf(decodes, resyncs, linearResyncs, previews)) {
            while (d.isNotEmpty() && nowMs - d.first().atMs > windowMs) d.removeFirst()
        }
        while (analyses.isNotEmpty() && nowMs - analyses.first().atMs > windowMs) analyses.removeFirst()
    }

    private fun push(d: ArrayDeque<Float>, v: Float) {
        d.addLast(v)
        while (d.size > historySize) d.removeFirst()
    }

    private inline fun <T> Collection<T>.avg(sel: (T) -> Float): Float =
        if (isEmpty()) 0f else (sumOf { sel(it).toDouble() } / size).toFloat()
}
