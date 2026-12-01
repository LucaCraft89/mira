// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.scan

import io.github.lucacraft89.mira.core.scanner.tracker.ScanEvent

/** Camera permission screen state. */
enum class CameraPermissionUi { Granted, AskFirst, Rationale, PermanentlyDenied }

fun cameraPermissionUi(granted: Boolean, requestedBefore: Boolean, shouldShowRationale: Boolean): CameraPermissionUi =
    when {
        granted -> CameraPermissionUi.Granted
        !requestedBefore -> CameraPermissionUi.AskFirst
        shouldShowRationale -> CameraPermissionUi.Rationale
        else -> CameraPermissionUi.PermanentlyDenied
    }

/**
 * Hands each one-shot [ScanEvent] to the UI exactly once, even if a StateFlow re-delivers the same list
 * or skips intermediate emissions (ids are strictly increasing).
 */
class ScanEventFilter {
    var lastHandledId: Long = Long.MIN_VALUE
        private set

    /**
     * Forget everything handled so far. A new controller (e.g. after returning from History) has a fresh tracker
     * whose event ids restart at 1; keeping the old high-water mark would silently drop its haptics and history saves.
     */
    fun reset() {
        lastHandledId = Long.MIN_VALUE
    }

    /** Returns the not-yet-handled events in id order and remembers them. */
    fun accept(events: List<ScanEvent>): List<ScanEvent> {
        val fresh = events.filter { it.id > lastHandledId }.sortedBy { it.id }
        if (fresh.isNotEmpty()) lastHandledId = fresh.last().id
        return fresh
    }
}

/** Gallery results shown through the dock while the camera keeps running. */
data class GallerySelection(
    val codes: List<io.github.lucacraft89.mira.core.scanner.tracker.DockedCode>,
    val index: Int = 0,
    /** Quad corners per code in image pixels (parallel to [codes]); empty when positions are unknown. */
    val corners: List<List<io.github.lucacraft89.mira.core.scanner.tracker.Point>> = emptyList(),
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
) {
    init {
        require(codes.isNotEmpty()) { "codes must not be empty" }
    }

    val current get() = codes[index.coerceIn(codes.indices)]
    fun next() = copy(index = (index + 1) % codes.size)

    /** Select the code with this text; unchanged when absent. */
    fun select(text: String): GallerySelection {
        val i = codes.indexOfFirst { it.text == text }
        return if (i < 0) this else copy(index = i)
    }
}

/** Scales a (w, h) image down so its longest side is at most [maxSide]; never scales up. */
fun downscaledSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= maxSide || longest <= 0) return width to height
    val scale = maxSide.toFloat() / longest
    return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
}

/** Landscape or wide window -> the dock becomes a side rail. */
fun useSideRail(widthDp: Float, heightDp: Float): Boolean = widthDp > heightDp || widthDp >= 840f

/**
 * Top-left position of an AR label for a code with [corners] (viewfinder px): centred above the code,
 * flipped below it when there is no room above, and always kept inside the container.
 */
fun labelTopLeft(
    corners: List<io.github.lucacraft89.mira.core.scanner.tracker.Point>,
    labelWidth: Float,
    labelHeight: Float,
    containerWidth: Float,
    containerHeight: Float,
    gap: Float,
    topInset: Float = 0f,
): Pair<Float, Float> {
    if (corners.isEmpty()) return 0f to 0f
    val cx = corners.map { it.x }.average().toFloat()
    val minY = corners.minOf { it.y }
    val maxY = corners.maxOf { it.y }
    val x = (cx - labelWidth / 2f).coerceIn(0f, maxOf(0f, containerWidth - labelWidth))
    var y = minY - gap - labelHeight
    if (y < topInset) y = maxY + gap
    y = y.coerceIn(0f, maxOf(0f, containerHeight - labelHeight))
    return x to y
}

/** Rounds a zoom ratio for display, e.g. 2.43f -> "2.4x". */
fun formatZoom(ratio: Float): String = "%.1f".format(java.util.Locale.ROOT, ratio) + "×"
