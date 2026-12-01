// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

/**
 * Ring buffer of gyroscope samples (device frame, rad/s, timestamps in the elapsedRealtime nanosecond clock)
 * with exact integration of the angular velocity over any interval inside it.
 *
 * Small-angle approximation: the rotation vector over an interval is the integral of angular velocity. Good to
 * well under 1% for the < 300 ms intervals used here.
 */
class GyroBuffer(private val capacity: Int = 4096) {
    private val ts = LongArray(capacity)
    private val wx = FloatArray(capacity)
    private val wy = FloatArray(capacity)
    private val wz = FloatArray(capacity)
    private var next = 0
    private var size = 0

    @Synchronized
    fun add(timestampNs: Long, x: Float, y: Float, z: Float) {
        // Ignore out-of-order samples (never happens with one sensor, but keep the invariant cheap to rely on).
        if (size > 0 && timestampNs <= ts[idx(size - 1)]) return
        ts[next] = timestampNs; wx[next] = x; wy[next] = y; wz[next] = z
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    @Synchronized
    fun clear() {
        size = 0
        next = 0
    }

    @Synchronized
    fun sampleCount(): Int = size

    /** Approximate sampling rate over the most recent samples, 0 when unknown. */
    @Synchronized
    fun rateHz(): Float {
        if (size < 3) return 0f
        val n = minOf(size - 1, 100)
        val span = ts[idx(size - 1)] - ts[idx(size - 1 - n)]
        return if (span <= 0) 0f else n * 1e9f / span
    }

    /**
     * Rotation vector (rad, device axes) accumulated between [fromNs] and [toNs]; negative when [toNs] < [fromNs].
     * Null when the interval is not covered: it starts before the oldest sample or ends more than [HOLD_NS]
     * after the newest one (within that, the last angular velocity is held).
     */
    @Synchronized
    fun integrate(fromNs: Long, toNs: Long): DoubleArray? {
        if (size < 2) return null
        var a = fromNs
        var b = toNs
        var sign = 1.0
        if (a > b) { val t = a; a = b; b = t; sign = -1.0 }
        val oldest = ts[idx(0)]
        val newest = ts[idx(size - 1)]
        if (a < oldest || b > newest + HOLD_NS) return null
        if (a == b) return doubleArrayOf(0.0, 0.0, 0.0)

        val out = DoubleArray(3)
        // Walk segments [i, i+1] from the newest backwards until we pass `a`.
        var i = size - 2
        while (i >= 0) {
            val t0 = ts[idx(i)]
            val t1 = ts[idx(i + 1)]
            if (t1 <= a) break
            if (t0 < b) {
                val s = maxOf(a, t0)
                val e = minOf(b, t1)
                if (e > s) addSegment(out, i, s, e)
            }
            i--
        }
        // Past the newest sample: hold its angular velocity.
        if (b > newest) {
            val s = maxOf(a, newest)
            val dt = (b - s) / 1e9
            val last = idx(size - 1)
            out[0] += wx[last] * dt; out[1] += wy[last] * dt; out[2] += wz[last] * dt
        }
        out[0] *= sign; out[1] *= sign; out[2] *= sign
        return out
    }

    private fun addSegment(out: DoubleArray, i: Int, s: Long, e: Long) {
        val a = idx(i)
        val b = idx(i + 1)
        val t0 = ts[a].toDouble()
        val span = (ts[b] - ts[a]).toDouble()
        val fs = (s - t0) / span
        val fe = (e - t0) / span
        val dt = (e - s) / 1e9
        out[0] += 0.5 * (lerp(wx[a], wx[b], fs) + lerp(wx[a], wx[b], fe)) * dt
        out[1] += 0.5 * (lerp(wy[a], wy[b], fs) + lerp(wy[a], wy[b], fe)) * dt
        out[2] += 0.5 * (lerp(wz[a], wz[b], fs) + lerp(wz[a], wz[b], fe)) * dt
    }

    private fun lerp(a: Float, b: Float, f: Double): Double = a + (b - a) * f

    /** Index of the [k]-th oldest sample (0 = oldest). */
    private fun idx(k: Int): Int = ((next - size + k) % capacity + capacity) % capacity

    companion object {
        /** How far past the newest sample the last angular velocity may be held. */
        const val HOLD_NS = 40_000_000L
    }
}
