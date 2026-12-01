package io.github.lucacraft89.mira.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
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

    init {
        scope.launch {
            store.data.collect { p ->
                _values.value = SettingsValues(
                    openLinksInCustomTab = p[CUSTOM_TAB] ?: false,
                    hapticsEnabled = p[HAPTICS] ?: true,
                )
            }
        }
    }

    override val openLinksInCustomTab: Boolean get() = _values.value.openLinksInCustomTab
    override val hapticsEnabled: Boolean get() = _values.value.hapticsEnabled

    fun setOpenLinksInCustomTab(enabled: Boolean) {
        _values.value = _values.value.copy(openLinksInCustomTab = enabled)
        scope.launch { store.edit { it[CUSTOM_TAB] = enabled } }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _values.value = _values.value.copy(hapticsEnabled = enabled)
        scope.launch { store.edit { it[HAPTICS] = enabled } }
    }

    private companion object {
        val CUSTOM_TAB = booleanPreferencesKey("open_links_custom_tab")
        val HAPTICS = booleanPreferencesKey("haptics")
    }
}
