// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning
import io.github.lucacraft89.mira.scan.SettingsReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_settings")

data class SettingsValues(
    val openLinksInCustomTab: Boolean = false,
    val hapticsEnabled: Boolean = true,
)

/**
 * User preferences in DataStore. History-specific settings (lock, pause) live in the history store itself
 * because it must read them synchronously at start-up.
 */
class AppSettings(context: Context, private val scope: CoroutineScope) : SettingsReader {
    private val store = context.applicationContext.settingsDataStore
    private val _values = MutableStateFlow(SettingsValues())
    val values: StateFlow<SettingsValues> = _values.asStateFlow()

    private val _tuning = MutableStateFlow(TrackingTuning())
    val tuning: StateFlow<TrackingTuning> = _tuning.asStateFlow()

    init {
        scope.launch {
            store.data.collect { p ->
                _values.value = SettingsValues(
                    openLinksInCustomTab = p[CUSTOM_TAB] ?: false,
                    hapticsEnabled = p[HAPTICS] ?: true,
                )
                _tuning.value = readTuning(p)
            }
        }
    }

    override val openLinksInCustomTab: Boolean get() = _values.value.openLinksInCustomTab
    override val hapticsEnabled: Boolean get() = _values.value.hapticsEnabled
    override val trackingTuning get() = tuning.value
    override fun onTuningChanged(tuning: io.github.lucacraft89.mira.core.scanner.debug.TrackingTuning) = setTuning(tuning)

    fun setOpenLinksInCustomTab(enabled: Boolean) {
        _values.value = _values.value.copy(openLinksInCustomTab = enabled)
        scope.launch { store.edit { it[CUSTOM_TAB] = enabled } }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _values.value = _values.value.copy(hapticsEnabled = enabled)
        scope.launch { store.edit { it[HAPTICS] = enabled } }
    }

    fun setTuning(t: TrackingTuning) {
        val clamped = sanitize(t)
        _tuning.value = clamped
        scope.launch {
            store.edit {
                it[DEBUG_ENABLED] = clamped.debugEnabled
                it[MOTION_TRACKING] = clamped.motionTracking
                it[PREDICTION] = clamped.prediction
                it[LEAD_MS] = clamped.leadMs
                it[SMOOTHER_OMEGA] = clamped.smootherOmega
                it[ANALYSIS_HEIGHT] = clamped.analysisHeight
                it[INERTIAL] = clamped.inertial
                it[FRAME_OVERLAY] = clamped.frameOverlay
                it[DISPLAY_LATENCY_MS] = clamped.displayLatencyMs
                it[TARGET_FPS] = clamped.targetFps
            }
        }
    }

    private fun readTuning(p: Preferences): TrackingTuning {
        val d = TrackingTuning()
        return sanitize(
            TrackingTuning(
                debugEnabled = p[DEBUG_ENABLED] ?: d.debugEnabled,
                motionTracking = p[MOTION_TRACKING] ?: d.motionTracking,
                prediction = p[PREDICTION] ?: d.prediction,
                leadMs = p[LEAD_MS] ?: d.leadMs,
                smootherOmega = p[SMOOTHER_OMEGA] ?: d.smootherOmega,
                analysisHeight = p[ANALYSIS_HEIGHT] ?: d.analysisHeight,
                inertial = p[INERTIAL] ?: d.inertial,
                frameOverlay = p[FRAME_OVERLAY] ?: d.frameOverlay,
                displayLatencyMs = p[DISPLAY_LATENCY_MS] ?: d.displayLatencyMs,
                targetFps = p[TARGET_FPS] ?: d.targetFps,
            ),
        )
    }

    private fun sanitize(t: TrackingTuning): TrackingTuning = t.copy(
        leadMs = t.leadMs.coerceIn(TrackingTuning.MIN_LEAD_MS, TrackingTuning.MAX_LEAD_MS),
        smootherOmega = (if (t.smootherOmega.isNaN()) TrackingTuning().smootherOmega else t.smootherOmega)
            .coerceIn(TrackingTuning.MIN_OMEGA, TrackingTuning.MAX_OMEGA),
        analysisHeight = if (t.analysisHeight in TrackingTuning.ANALYSIS_HEIGHTS) t.analysisHeight else TrackingTuning().analysisHeight,
        displayLatencyMs = t.displayLatencyMs.coerceIn(TrackingTuning.MIN_DISPLAY_LATENCY_MS, TrackingTuning.MAX_DISPLAY_LATENCY_MS),
        targetFps = if (t.targetFps in TrackingTuning.TARGET_FPS_OPTIONS) t.targetFps else TrackingTuning().targetFps,
    )

    private companion object {
        val DEBUG_ENABLED = booleanPreferencesKey("tuning_debug_enabled")
        val MOTION_TRACKING = booleanPreferencesKey("tuning_motion_tracking")
        val PREDICTION = booleanPreferencesKey("tuning_prediction")
        val LEAD_MS = intPreferencesKey("tuning_lead_ms")
        val SMOOTHER_OMEGA = floatPreferencesKey("tuning_smoother_omega")
        val ANALYSIS_HEIGHT = intPreferencesKey("tuning_analysis_height")
        val INERTIAL = booleanPreferencesKey("tuning_inertial")
        val FRAME_OVERLAY = booleanPreferencesKey("tuning_frame_overlay")
        val DISPLAY_LATENCY_MS = intPreferencesKey("tuning_display_latency_ms")
        val TARGET_FPS = intPreferencesKey("tuning_target_fps")
        val CUSTOM_TAB = booleanPreferencesKey("open_links_custom_tab")
        val HAPTICS = booleanPreferencesKey("haptics")
    }
}
