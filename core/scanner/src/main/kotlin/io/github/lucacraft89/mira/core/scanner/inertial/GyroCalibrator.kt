// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import kotlin.math.abs
import kotlin.math.sqrt

enum class InertialState { Off, Calibrating, Active, Unreliable }

/**
 * Checks the gyro model against what the camera actually saw, and learns a per-axis gain. Each analysed frame gives
 * a pair (predicted, measured) of image motion over the same interval; a forgetting least-squares fit gives
 * `measured ≈ gain * predicted`. A wrong sign, a wrong focal length or a time-offset problem shows up as a gain
 * far from 1 or a poor correlation, in which case inertial prediction is withheld ([InertialState.Unreliable]) and
 * the caller falls back to the visual-velocity prediction. This is what makes the (device-untestable) axis and
 * intrinsics assumptions safe.
 */
class GyroCalibrator(
    private val forget: Double = 0.97,
    /** Frames with less predicted motion than this (px, or rad for roll) carry no information. */
    private val minSignalPx: Float = 0.8f,
    private val minSignalRad: Float = 0.004f,
    private val minSamples: Int = 12,
    /** Gains outside this are clamped when applied. */
    private val gainRange: ClosedFloatingPointRange<Float> = 0.3f..3.0f,
    /** To become Active the gyro must agree well with vision on every axis that has data... */
    private val promoteGain: ClosedFloatingPointRange<Float> = 0.4f..2.5f,
    private val promoteCorrelation: Double = 0.6,
    /** ...but once Active it is only dropped after it disagrees clearly for a while (no flapping at the boundary). */
    private val holdGain: ClosedFloatingPointRange<Float> = 0.3f..3.0f,
    private val holdCorrelation: Double = 0.4,
    private val demoteAfter: Int = 10,
) {
    private class Axis {
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0; var n = 0.0
        fun add(pred: Double, meas: Double, forget: Double) {
            sxy = sxy * forget + pred * meas
            sxx = sxx * forget + pred * pred
            syy = syy * forget + meas * meas
            n = n * forget + 1.0
        }
        val gain get() = if (sxx > 1e-9) sxy / sxx else 1.0
        val corr get() = if (sxx > 1e-9 && syy > 1e-9) sxy / sqrt(sxx * syy) else 0.0
        fun reset() { sxy = 0.0; sxx = 0.0; syy = 0.0; n = 0.0 }
    }

    private val ax = Axis()
    private val ay = Axis()
    private val az = Axis()

    @get:Synchronized
    var state: InertialState = InertialState.Calibrating
        private set

    /**
     * Learned gains. Negative values are legitimate: a gyro axis that is consistently *opposite* to vision (high
     * |correlation|, negative slope) is a sign convention difference, and the model simply flips it.
     */
    val gains: RotationGains
        @Synchronized get() = RotationGains(
            x = if (known(ax)) clampGain(ax.gain) else 1f,
            y = if (known(ay)) clampGain(ay.gain) else 1f,
            roll = if (known(az)) clampGain(az.gain) else 1f,
        )

    // Diagnostics for the debug panel.
    @get:Synchronized val corrX: Float get() = ax.corr.toFloat()
    @get:Synchronized val corrY: Float get() = ay.corr.toFloat()
    @get:Synchronized val rawGainX: Float get() = ax.gain.toFloat()
    @get:Synchronized val rawGainY: Float get() = ay.gain.toFloat()
    @get:Synchronized val knownX: Boolean get() = known(ax)
    @get:Synchronized val knownY: Boolean get() = known(ay)

    /**
     * @param predictedX/Y gyro-predicted image-centre shift (px) over the frame interval, with unit gains
     * @param predictedRoll gyro-predicted scene rotation (rad)
     * @param measured* what the visual motion estimator measured over the same interval
     */
    @Synchronized
    fun update(
        predictedX: Float, predictedY: Float, predictedRoll: Float,
        measuredX: Float, measuredY: Float, measuredRoll: Float,
    ) {
        if (abs(predictedX) >= minSignalPx || abs(measuredX) >= minSignalPx) ax.add(predictedX.toDouble(), measuredX.toDouble(), forget)
        if (abs(predictedY) >= minSignalPx || abs(measuredY) >= minSignalPx) ay.add(predictedY.toDouble(), measuredY.toDouble(), forget)
        if (abs(predictedRoll) >= minSignalRad || abs(measuredRoll) >= minSignalRad) az.add(predictedRoll.toDouble(), measuredRoll.toDouble(), forget)
        state = evaluate()
    }

    @Synchronized
    fun reset() {
        ax.reset(); ay.reset(); az.reset()
        badStreak = 0
        state = InertialState.Calibrating
    }

    private fun known(a: Axis) = a.n >= minSamples

    private fun clampGain(g: Double): Float {
        val mag = abs(g).toFloat().coerceIn(gainRange)
        return if (g < 0) -mag else mag
    }

    private fun promoteOk(a: Axis) = abs(a.gain).toFloat() in promoteGain && abs(a.corr) >= promoteCorrelation

    private fun holdOk(a: Axis) = abs(a.gain).toFloat() in holdGain && abs(a.corr) >= holdCorrelation

    private var badStreak = 0

    private fun evaluate(): InertialState {
        val known = listOf(ax, ay).filter { known(it) }
        if (known.isEmpty()) return InertialState.Calibrating
        if (state == InertialState.Active) {
            badStreak = if (known.any { !holdOk(it) }) badStreak + 1 else 0
            if (badStreak < demoteAfter) return InertialState.Active
            badStreak = 0
            return InertialState.Unreliable
        }
        badStreak = 0
        // Any axis with enough data that disagrees with the model makes the whole model untrustworthy.
        return if (known.all { promoteOk(it) }) InertialState.Active else InertialState.Unreliable
    }
}
