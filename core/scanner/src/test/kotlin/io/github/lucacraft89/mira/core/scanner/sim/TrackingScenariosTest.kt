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
        // The gyro bridges 0.5 s; adding the last vision frame's residual to it costs a little at the tail.
        "vision-dropout" to Budget(1.0, 1.75, 2.0, 1.5),
        // Rolling shutter shears moving images, which a similarity cannot describe: a known limit, budgeted so it
        // cannot silently get worse.
        "handheld-paper" to Budget(2.5, 4.5, 6.0, 3.5),
        "rolling-shutter-pan" to Budget(4.5, 8.0, 10.0, 5.5),
        // Multi-frame vision gaps under hand translation the gyro cannot see, at violent accelerations: the floor is
        // physics, the budget guards the trend (see the gyro-vs-coast test below).
        "handheld-misses" to Budget(16.0, 45.0, 60.0, 20.0),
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
    fun aGyroThatSeesOnlyPartOfTheMotionIsStillTrustedAndBeatsCoasting() {
        // Field reports: R² 0.6-0.7 on moving phones, never trusted at the old 0.75 threshold.
        val s = Scenarios.ALL.first { it.name == "handheld-misses" }
        var pipeline: EnginePipeline? = null
        val withGyro = SimRunner.run(s) { EnginePipeline(it).also { p -> pipeline = p } }
        val without = SimRunner.run(s) { EnginePipeline(it, useGyro = false) }
        println(withGyro)
        println(without)
        assertTrue(pipeline!!.engine.gyroModel.trusted)
        assertTrue(pipeline!!.results.count { it.source == MotionSource.Gyro } > pipeline!!.results.count { it.source == MotionSource.Coast })
        assertTrue("gyro ${withGyro.meanErr} vs coast ${without.meanErr}", withGyro.meanErr < without.meanErr)
        assertTrue("gyro max ${withGyro.maxErr} vs coast ${without.maxErr}", withGyro.maxErr < without.maxErr)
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
