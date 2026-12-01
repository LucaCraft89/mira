// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.debug

/**
 * Collects pipeline timings and turns them into [DebugStats] snapshots. Windowed averages (default 2 s) so the
 * numbers react to what the user is doing now; a rolling history feeds the sparklines. Thread-safe.
 */
class StatsCollector(private val windowMs: Long = 2000, private val historySize: Int = DebugStats.HISTORY) {
    private class Analysis(
        val atMs: Long, val totalMs: Float, val downsampleMs: Float, val motionMs: Float,
        val motionOk: Boolean, val inliers: Int, val confidence: Float, val frameAgeMs: Float?,
        val gyroFallback: Boolean,
    )

    private class Decode(val atMs: Long, val decodeMs: Float, val latencyMs: Float?)

    private class Resync(val atMs: Long, val px: Float)

    private val resyncs = ArrayDeque<Resync>()
    private val analyses = ArrayDeque<Analysis>()
    private val decodes = ArrayDeque<Decode>()
    private val fpsHist = ArrayDeque<Float>()
    private val analysisHist = ArrayDeque<Float>()
    private val decodeHist = ArrayDeque<Float>()
    private val ageHist = ArrayDeque<Float>()

    @Synchronized
    fun onAnalysis(
        nowMs: Long, totalMs: Float, downsampleMs: Float, motionMs: Float,
        motionOk: Boolean, inliers: Int, confidence: Float, frameAgeMs: Float?,
        gyroFallback: Boolean = false,
    ) {
        analyses.addLast(Analysis(nowMs, totalMs, downsampleMs, motionMs, motionOk, inliers, confidence, frameAgeMs, gyroFallback))
        prune(nowMs)
    }

    @Synchronized
    fun onDecode(nowMs: Long, decodeMs: Float, latencyMs: Float?) {
        decodes.addLast(Decode(nowMs, decodeMs, latencyMs))
        prune(nowMs)
    }

    /** Dead-reckoning drift found when a fresh decode arrived, view px. */
    @Synchronized
    fun onResync(nowMs: Long, px: Float) {
        resyncs.addLast(Resync(nowMs, px))
        prune(nowMs)
    }

    @Synchronized
    fun reset() {
        resyncs.clear()
        analyses.clear(); decodes.clear()
        fpsHist.clear(); analysisHist.clear(); decodeHist.clear(); ageHist.clear()
    }

    /**
     * Fills the numeric fields of [base] (which carries the descriptive strings) from the current window and
     * appends one point to each history series.
     */
    @Synchronized
    fun snapshot(nowMs: Long, base: DebugStats): DebugStats {
        prune(nowMs)
        val spanSec = spanSeconds(nowMs)
        val fps = if (analyses.size >= 2) (analyses.size - 1) / spanSec else 0f
        val aAvg = analyses.avg { it.totalMs }
        val aMax = analyses.maxOfOrNull { it.totalMs } ?: 0f
        val ages = analyses.mapNotNull { it.frameAgeMs }
        val ageAvg = if (ages.isEmpty()) 0f else ages.average().toFloat()
        val dAvg = decodes.avg { it.decodeMs }
        val dMax = decodes.maxOfOrNull { it.decodeMs } ?: 0f
        val lat = decodes.mapNotNull { it.latencyMs }
        val ok = analyses.count { it.motionOk }
        val okInl = analyses.filter { it.motionOk }

        push(fpsHist, fps); push(analysisHist, aAvg); push(decodeHist, dAvg); push(ageHist, ageAvg)

        return base.copy(
            analysisFps = fps,
            analysisMsAvg = aAvg,
            analysisMsMax = aMax,
            downsampleMsAvg = analyses.avg { it.downsampleMs },
            motionMsAvg = analyses.avg { it.motionMs },
            motionOkPercent = if (analyses.isEmpty()) 0f else 100f * ok / analyses.size,
            motionGyroPercent = if (analyses.isEmpty()) 0f else 100f * analyses.count { it.gyroFallback } / analyses.size,
            motionInliersAvg = if (okInl.isEmpty()) 0f else okInl.map { it.inliers }.average().toFloat(),
            motionConfidenceAvg = if (okInl.isEmpty()) 0f else okInl.map { it.confidence }.average().toFloat(),
            decodeMsAvg = dAvg,
            decodeMsMax = dMax,
            decodesPerSecond = if (decodes.size >= 1) decodes.size / spanSec.coerceAtLeast(0.001f) else 0f,
            frameAgeMsAvg = ageAvg,
            frameAgeKnown = ages.isNotEmpty(),
            decodeLatencyMsAvg = if (lat.isEmpty()) 0f else lat.average().toFloat(),
            history = StatsHistory(fpsHist.toList(), analysisHist.toList(), decodeHist.toList(), ageHist.toList()),
            resyncErrorPxAvg = if (resyncs.isEmpty()) 0f else resyncs.map { it.px.toDouble() }.average().toFloat(),
            resyncErrorPxMax = resyncs.maxOfOrNull { it.px } ?: 0f,
        )
    }

    private fun spanSeconds(nowMs: Long): Float {
        val first = analyses.firstOrNull()?.atMs ?: return 1f
        val last = analyses.lastOrNull()?.atMs ?: return 1f
        // With >= 2 samples use their real span; otherwise fall back to the window length.
        val span = if (analyses.size >= 2) last - first else minOf(windowMs, nowMs - first)
        return (span / 1000f).coerceAtLeast(0.001f)
    }

    private fun prune(nowMs: Long) {
        while (analyses.isNotEmpty() && nowMs - analyses.first().atMs > windowMs) analyses.removeFirst()
        while (decodes.isNotEmpty() && nowMs - decodes.first().atMs > windowMs) decodes.removeFirst()
        while (resyncs.isNotEmpty() && nowMs - resyncs.first().atMs > windowMs) resyncs.removeFirst()
    }

    private fun push(d: ArrayDeque<Float>, v: Float) {
        d.addLast(v)
        while (d.size > historySize) d.removeFirst()
    }

    private inline fun <T> ArrayDeque<T>.avg(sel: (T) -> Float): Float =
        if (isEmpty()) 0f else (sumOf { sel(it).toDouble() } / size).toFloat()
}
