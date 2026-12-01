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
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyro: Sensor? = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var thread: HandlerThread? = null

    val available: Boolean get() = gyro != null

    fun start() {
        val sensor = gyro ?: return
        if (thread != null) return
        val t = HandlerThread("mira-gyro").also { it.start() }
        thread = t
        manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_FASTEST, Handler(t.looper))
    }

    fun stop() {
        manager.unregisterListener(this)
        thread?.quitSafely()
        thread = null
        buffer.clear()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE || event.values.size < 3) return
        buffer.add(event.timestamp, event.values[0], event.values[1], event.values[2])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
