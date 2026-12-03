// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.sim

import io.github.lucacraft89.mira.core.scanner.inertial.GyroBuffer
import io.github.lucacraft89.mira.core.scanner.track.DecodedQuad
import io.github.lucacraft89.mira.core.scanner.track.EngineConfig
import io.github.lucacraft89.mira.core.scanner.track.FrameResult
import io.github.lucacraft89.mira.core.scanner.track.FramePrep
import io.github.lucacraft89.mira.core.scanner.track.TrackingEngine
import io.github.lucacraft89.mira.core.scanner.tracker.Point

/** Drives [TrackingEngine] exactly as the camera controller does (crop copy, downsample, engine). */
class EnginePipeline(
    gyro: GyroBuffer?,
    config: EngineConfig = EngineConfig(),
    override val name: String = "new",
    private val useGyro: Boolean = true,
) : SimPipeline {
    val engine = TrackingEngine(gyro, config)
    private var crop = ByteArray(0)
    private val scratch = ByteArray(1 shl 20)
    private val small = ByteArray(1 shl 20)
    val results = ArrayList<FrameResult>()

    override fun onFrame(plane: ByteArray, sensor: SimSensor, tsNs: Long, zoom: Float): Map<String, List<Point>> {
        val s = sensor
        if (crop.size < s.cropWidth * s.cropHeight) crop = ByteArray(s.cropWidth * s.cropHeight)
        FramePrep.copyCrop(plane, s.rowStride, s.cropLeft, s.cropTop, s.cropWidth, s.cropHeight, crop)
        val f = FramePrep.factorFor(s.cropWidth, s.cropHeight)
        val img = FramePrep.downsampleUpright(crop, s.cropWidth, s.cropHeight, s.rotation, f, scratch, small)
        val r = engine.onFrame(img, f.toFloat(), tsNs, zoom, useGyro)
        results += r
        return r.tracks
    }

    override fun onDecoded(frameTsNs: Long, codes: Map<String, List<Point>>) {
        engine.submitDecode(frameTsNs, codes.map { (t, c) -> DecodedQuad(t, c) })
    }

    override fun quadsAt(tsNs: Long): Map<String, List<Point>> = engine.quadsAt(tsNs)
}
