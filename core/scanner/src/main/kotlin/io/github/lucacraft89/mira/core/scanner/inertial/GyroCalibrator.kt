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
    private val gainRange: ClosedFloatingPointRange<Float> = 0.5f..2.0f,
    private val minCorrelation: Double = 0.7,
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

    val gains: RotationGains
        @Synchronized get() = RotationGains(
            x = if (known(ax)) ax.gain.toFloat().coerceIn(gainRange) else 1f,
            y = if (known(ay)) ay.gain.toFloat().coerceIn(gainRange) else 1f,
            roll = if (known(az)) az.gain.toFloat().coerceIn(gainRange) else 1f,
        )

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
        state = InertialState.Calibrating
    }

    private fun known(a: Axis) = a.n >= minSamples

    private fun consistent(a: Axis) = a.gain.toFloat() in gainRange && a.corr >= minCorrelation

    private fun evaluate(): InertialState {
        val axes = listOf(ax, ay)
        val known = axes.filter { known(it) }
        if (known.isEmpty()) return InertialState.Calibrating
        // Any axis with enough data that disagrees with the model makes the whole model untrustworthy.
        return if (known.all { consistent(it) }) InertialState.Active else InertialState.Unreliable
    }
}
