// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread

/**
 * Streams gyroscope samples into a [GyroBuffer]. Sensor timestamps are on the elapsedRealtime clock, the same clock
 * as camera frame timestamps when the camera reports a realtime timestamp source. Sampling is capped at 200 Hz
 * without the high-sampling-rate permission, which is plenty for ~100 ms intervals.
 */
class GyroSource(context: Context, private val buffer: GyroBuffer) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gyro: Sensor? = runCatching { manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) }.getOrNull()
    private var thread: HandlerThread? = null

    /** False when there is no gyroscope or the platform refused the registration. */
    @Volatile
    var available: Boolean = gyro != null
        private set

    /** Never throws: the gyro is an optional enhancement and must not be able to stop the camera. */
    fun start() {
        val sensor = gyro ?: return
        if (thread != null) return
        val t = HandlerThread("mira-gyro").also { it.start() }
        val registered = try {
            // 200 Hz is the most an app may ask for without HIGH_SAMPLING_RATE_SENSORS (Android 12+ throws above it).
            manager?.registerListener(this, sensor, SAMPLING_PERIOD_US, Handler(t.looper)) == true
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
        if (registered) {
            thread = t
        } else {
            t.quitSafely()
            available = false
        }
    }

    fun stop() {
        runCatching { manager?.unregisterListener(this) }
        thread?.quitSafely()
        thread = null
        buffer.clear()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE || event.values.size < 3) return
        buffer.add(event.timestamp, event.values[0], event.values[1], event.values[2])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        /** 5000 us = 200 Hz, the platform limit for apps without the high-sampling-rate permission. */
        const val SAMPLING_PERIOD_US = 5_000
    }
}
