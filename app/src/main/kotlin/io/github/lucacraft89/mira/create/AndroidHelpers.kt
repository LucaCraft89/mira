// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads a picked image as a software ARGB bitmap, longest side <= [maxPx]. Null on failure. */
object LogoLoader {
    const val MAX_PX = 1024

    suspend fun load(context: Context, uri: Uri, maxPx: Int = MAX_PX): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (w, h) = LogoFit.downscaled(info.size.width, info.size.height, maxPx)
                decoder.setTargetSize(w, h)
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }
}

/** Raises the window brightness to maximum and keeps the screen on; [restore] undoes both. */
class WindowBrightness(private val window: Window) {
    private val previous = window.attributes.screenBrightness
    private var keptOn = false

    fun raise() {
        val lp = window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
        window.attributes = lp
        if (window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            keptOn = true
        }
    }

    fun restore() {
        val lp = window.attributes
        lp.screenBrightness = previous
        window.attributes = lp
        if (keptOn) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        keptOn = false
    }
}

/** While [active] is in composition, the window brightness is at maximum. */
@Composable
fun MaxBrightnessEffect(active: Boolean = true) {
    val window = LocalActivity.current?.window
    DisposableEffect(window, active) {
        val b = if (active && window != null) WindowBrightness(window).also { it.raise() } else null
        onDispose { b?.restore() }
    }
}
