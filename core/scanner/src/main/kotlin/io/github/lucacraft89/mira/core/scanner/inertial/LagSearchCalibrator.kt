// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import kotlin.math.abs

/**
 * Camera and gyro timestamps are rarely aligned (the camera stamps the start of the exposure, the gyro the moment of
 * the reading), and a few tens of milliseconds destroy the correlation for hand-held motion. This runs one
 * [GyroCalibrator] per candidate time offset on the same visual measurements and keeps the offset whose gyro
 * prediction correlates best, i.e. online temporal calibration.
 *
 * `offset > 0` means: read the gyro that much *later* than the camera timestamp says.
 */
class LagSearchCalibrator(
    val offsetsMs: List<Int> = (-30..90 step 10).toList(),
    private val defaultOffsetMs: Int = 20,
    /** A new offset must beat the current one by this much (sum of |corr| over known axes) to take over. */
    private val switchMargin: Double = 0.03,
) {
    private val cals = offsetsMs.associateWith { GyroCalibrator() }

    @get:Synchronized
    var bestOffsetMs: Int = defaultOffsetMs.coerceIn(offsetsMs.first(), offsetsMs.last())
        private set

    private fun best() = cals.getValue(nearest(bestOffsetMs))

    private fun nearest(ms: Int) = offsetsMs.minBy { abs(it - ms) }

    val state: InertialState @Synchronized get() = best().state
    val gains: RotationGains @Synchronized get() = best().gains
    val corrX: Float @Synchronized get() = best().corrX
    val corrY: Float @Synchronized get() = best().corrY
    val rawGainX: Float @Synchronized get() = best().rawGainX
    val rawGainY: Float @Synchronized get() = best().rawGainY

    /**
     * @param predict gyro-predicted (shiftX, shiftY, roll) for the frame interval when the gyro is read [offset] ms
     * later than the camera timestamps; null when the gyro buffer does not cover that window
     */
    @Synchronized
    fun update(predict: (offsetMs: Int) -> Triple<Float, Float, Float>?, measuredX: Float, measuredY: Float, measuredRoll: Float) {
        for ((off, cal) in cals) {
            val p = predict(off) ?: continue
            cal.update(p.first, p.second, p.third, measuredX, measuredY, measuredRoll)
        }
        val currentScore = score(best())
        val (bestOff, bestScore) = cals.map { (off, cal) -> off to score(cal) }.maxBy { it.second }
        if (bestOff != bestOffsetMs && bestScore > currentScore + switchMargin) bestOffsetMs = bestOff
    }

    @Synchronized
    fun reset() {
        cals.values.forEach { it.reset() }
        bestOffsetMs = defaultOffsetMs.coerceIn(offsetsMs.first(), offsetsMs.last())
    }

    private fun score(c: GyroCalibrator): Double {
        var s = 0.0
        if (c.knownX) s += abs(c.corrX)
        if (c.knownY) s += abs(c.corrY)
        return s
    }
}
