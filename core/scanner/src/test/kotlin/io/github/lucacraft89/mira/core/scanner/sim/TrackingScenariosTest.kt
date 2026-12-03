// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.sim

import io.github.lucacraft89.mira.core.scanner.track.EngineConfig
import io.github.lucacraft89.mira.core.scanner.track.MotionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end: rendered camera frames -> crop copy -> downsample -> [TrackingEngine], with a fake decoder (90 ms,
 * 0.6 px corner noise, fails above 900 px/s) and a synthetic gyro whose axes, signs, scale and 20 ms lag the engine
 * has to learn. Errors are corner distances in upright analysis px (576 x 1280 frame, 200 px code).
 *
 * The decoder noise alone gives ~0.75 px mean error, so the budgets below are close to the floor. For reference,
 * the pre-rewrite pipeline measured: parallax 19.7 px mean, moving-code 49.4, vision-dropout 26.8 (max 243),
 * preview frames during shake 8.9.
 */
class TrackingScenariosTest {
    private class Budget(val mean: Double, val p95: Double, val max: Double, val preview: Double)

    private val default = Budget(mean = 1.0, p95 = 1.5, max = 2.0, preview = 1.5)
    private val budgets = mapOf(
        // Half a frame of extrapolation under strong acceleration (3 Hz shake) cannot be exact.
        "fast-pan" to Budget(1.0, 1.5, 2.0, 4.0),
        "shake" to Budget(1.0, 1.5, 2.0, 6.5),
        // Motion blur makes vision a little noisier.
        "blur-swing" to Budget(1.5, 3.0, 3.5, 4.0),
    )

    private fun check(name: String, r: SimResult, b: Budget) {
        println(r)
        assertTrue("$name mean ${r.meanErr}", r.meanErr <= b.mean)
        assertTrue("$name p95 ${r.p95Err}", r.p95Err <= b.p95)
        assertTrue("$name max ${r.maxErr}", r.maxErr <= b.max)
        assertTrue("$name preview ${r.previewMeanErr}", r.previewMeanErr <= b.preview)
        assertEquals("$name lost", 0.0, r.lostPct, 0.0)
    }

    @Test
    fun everyScenarioStaysWithinItsErrorBudget() {
        for (s in Scenarios.ALL) check(s.name, SimRunner.run(s) { EnginePipeline(it) }, budgets[s.name] ?: default)
    }

    @Test
    fun theGyroCarriesTheOutlineThroughFramesVisionCannotUse() {
        val s = Scenarios.ALL.first { it.name == "vision-dropout" }
        var pipeline: EnginePipeline? = null
        val withGyro = SimRunner.run(s) { EnginePipeline(it).also { p -> pipeline = p } }
        val without = SimRunner.run(s) { EnginePipeline(it, useGyro = false) }
        println(withGyro)
        println(without)
        assertTrue(pipeline!!.results.count { it.source == MotionSource.Gyro } >= 12)
        assertTrue("gyro max ${withGyro.maxErr}", withGyro.maxErr < 3.0)
        assertTrue("without gyro the outline is lost by far: ${without.maxErr}", without.maxErr > 50.0)
        assertEquals(20, pipeline!!.engine.gyroModel.lagMs)
    }

    @Test
    fun perCodeTrackingIsWhatHandlesParallaxAndCodesMovedByHand() {
        for (name in listOf("parallax", "moving-code")) {
            val s = Scenarios.ALL.first { it.name == name }
            val globalOnly = SimRunner.run(s) { EnginePipeline(it, EngineConfig(localRefine = false), name = "glob") }
            println(globalOnly)
            assertTrue("$name without per-code tracking should drift: ${globalOnly.meanErr}", globalOnly.meanErr > 10.0)
        }
    }
}
