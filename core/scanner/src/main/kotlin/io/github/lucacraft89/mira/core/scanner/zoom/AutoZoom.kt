// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.zoom

import kotlin.math.max
import kotlin.math.min

data class AutoZoomConfig(
    /** A code smaller than this fraction of the frame's short edge is "too small" (1080p decodes down to ~5%, see docs/DECODING_BASELINE.md). */
    val smallFraction: Float = 0.08f,
    /** Zoom in aiming for this fraction. */
    val targetFraction: Float = 0.2f,
    /** A code bigger than this (while auto-zoomed) triggers zooming back out. */
    val largeFraction: Float = 0.65f,
    /** The code must stay small this long before we react. */
    val sustainMs: Long = 350,
    /** Minimum gap between two automatic zoom changes. */
    val cooldownMs: Long = 700,
    /** After any manual zoom, leave the camera alone for this long. */
    val userHoldMs: Long = 4000,
    /** Never automatically exceed this ratio. */
    val maxAutoZoom: Float = 5f,
    /** Largest single multiplicative step. */
    val maxStep: Float = 2f,
    /** With nothing detected for this long, return to the zoom we had before auto-zooming. */
    val resetAfterAbsenceMs: Long = 2500,
)

/**
 * Pure policy for Lens-style auto-zoom. Feed it the size of the biggest detection (including
 * detected-but-undecodable symbols) once per analysed frame; it returns a new zoom ratio to apply
 * or null to leave the camera alone. Deterministic: time is passed in.
 */
class AutoZoom(private val config: AutoZoomConfig = AutoZoomConfig()) {
    private var smallSince: Long? = null
    private var lastChangeAt: Long = Long.MIN_VALUE / 2
    private var lastUserAt: Long = Long.MIN_VALUE / 2
    private var lastSeenAt: Long? = null
    private var baseZoom: Float? = null

    fun onUserZoom(nowMs: Long) {
        lastUserAt = nowMs
        smallSince = null
        baseZoom = null
    }

    /** @param sizeFraction size of the largest detection, or null when nothing was detected. */
    fun update(nowMs: Long, sizeFraction: Float?, currentZoom: Float, minZoom: Float, maxZoom: Float): Float? {
        if (nowMs - lastUserAt < config.userHoldMs) return null

        if (sizeFraction == null) {
            smallSince = null
            val base = baseZoom
            val seen = lastSeenAt
            if (base != null && seen != null && nowMs - seen >= config.resetAfterAbsenceMs &&
                nowMs - lastChangeAt >= config.cooldownMs
            ) {
                baseZoom = null
                lastChangeAt = nowMs
                return base.coerceIn(minZoom, maxZoom).takeIf { it != currentZoom }
            }
            return null
        }
        lastSeenAt = nowMs

        val cap = min(maxZoom, config.maxAutoZoom)
        if (sizeFraction < config.smallFraction && sizeFraction > 0f) {
            val since = smallSince ?: nowMs.also { smallSince = it }
            if (nowMs - since < config.sustainMs) return null
            if (nowMs - lastChangeAt < config.cooldownMs) return null
            if (currentZoom >= cap - 0.01f) return null
            val step = (config.targetFraction / sizeFraction).coerceIn(1.05f, config.maxStep)
            val next = min(currentZoom * step, cap)
            if (baseZoom == null) baseZoom = currentZoom
            lastChangeAt = nowMs
            smallSince = null
            return next
        }
        smallSince = null

        if (sizeFraction > config.largeFraction && baseZoom != null &&
            currentZoom > max(minZoom, 1f) && nowMs - lastChangeAt >= config.cooldownMs
        ) {
            val next = max(currentZoom * (config.targetFraction / sizeFraction).coerceIn(0.5f, 0.95f), max(minZoom, baseZoom ?: minZoom))
            lastChangeAt = nowMs
            return next.takeIf { it < currentZoom - 0.01f }
        }
        return null
    }
}
