// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import android.hardware.camera2.CameraCharacteristics
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo

/** Lens facts needed to turn a rotation into pixel motion. */
data class LensFacts(
    /** Focal length expressed in *sensor-width fractions*: focal_mm / sensor_width_mm (so f_px = this * image width px). */
    val focalOverWidth: Float,
    val source: String,
) {
    fun focalPx(imageWidthPx: Float, zoom: Float): Float = focalOverWidth * imageWidthPx * zoom

    companion object {
        /** Typical phone main camera: ~75° horizontal FOV on the long edge => f ≈ 0.65 * width. */
        val FALLBACK = LensFacts(0.65f, "fallback 0.65 x width")
    }
}

object CameraIntrinsics {
    /** Reads focal length and physical sensor width from Camera2 characteristics, via CameraX's interop. */
    @OptIn(ExperimentalCamera2Interop::class)
    fun lensFacts(info: CameraInfo): LensFacts {
        return runCatching {
            val c2 = Camera2CameraInfo.from(info)
            val focalMm = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val sizeMm = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            if (focalMm != null && sizeMm != null && sizeMm.width > 0f && focalMm > 0f) {
                LensFacts(focalMm / sizeMm.width, "camera2 %.2f mm / %.2f mm".format(focalMm, sizeMm.width))
            } else {
                LensFacts.FALLBACK
            }
        }.getOrDefault(LensFacts.FALLBACK)
    }
}
