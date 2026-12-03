// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.sim

import io.github.lucacraft89.mira.core.scanner.track.MotionSource
import org.junit.Test

/**
 * Prints per-scenario error, motion-source shares and gyro fit (diagnostics; no assertions). Skipped unless SIM_DIAG
 * is set: `SIM_DIAG=1 SIM_ONLY=small-codes SIM_FRAMES=1 ./gradlew :core:scanner:testDebugUnitTest --tests '*SimDiag*' -i`
 * (also SIM_LAGS, SIM_NOGYRO, SIM_DECAY).
 */
class SimDiagTest {
    private fun cfg() = io.github.lucacraft89.mira.core.scanner.track.EngineConfig(
        coastDecay = System.getenv("SIM_DECAY")?.toFloat() ?: 0.85f,
    )

    @Test
    fun printAll() {
        org.junit.Assume.assumeTrue(System.getenv("SIM_DIAG") != null)
        val only = System.getenv("SIM_ONLY")
        for (s in Scenarios.ALL) {
            if (only != null && s.name !in only.split(',')) continue
            var p: EnginePipeline? = null
            val perFrame = HashMap<Int, Double>()
            val r = SimRunner.run(s, { k, e -> perFrame[k] = e }) { EnginePipeline(it, cfg()).also { x -> p = x } }
            if (System.getenv("SIM_FRAMES") != null) {
                println(p!!.results.withIndex().joinToString(" ") { (k, fr) ->
                    "%d%s%s:%.0f".format(k, fr.source.name.take(1), if (fr.resyncErrors.isEmpty()) "" else "*", perFrame[k] ?: -1.0)
                })
            }
            val res = p!!.results.drop(1)
            fun pct(src: MotionSource) = 100.0 * res.count { it.source == src } / res.size
            println("%s | vision %.0f%% gyro %.0f%% coast %.0f%% | inl %.1f conf %.2f | gyro %s R2 %.2f/%.2f lag %d".format(
                r, pct(MotionSource.Vision), pct(MotionSource.Gyro), pct(MotionSource.Coast),
                res.filter { it.source == MotionSource.Vision }.map { it.inliers }.average(),
                res.filter { it.source == MotionSource.Vision }.map { it.confidence.toDouble() }.average(),
                p!!.engine.gyroModel.trusted, p!!.engine.gyroModel.r2x, p!!.engine.gyroModel.r2y, p!!.engine.gyroModel.lagMs))
            if (System.getenv("SIM_LAGS") != null) println("      " + p!!.engine.gyroModel.candidates().joinToString(" | "))
            if (System.getenv("SIM_NOGYRO") != null) println("      no gyro: " + SimRunner.run(s) { EnginePipeline(it, cfg(), useGyro = false) })
        }
    }
}
