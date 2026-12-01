// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.createPresetDataStore: DataStore<Preferences> by preferencesDataStore(name = "create_style_presets")

/** DataStore-backed [PresetStore]; one string preference per preset (`preset_<id>`). */
class DataStorePresetStore(
    private val store: DataStore<Preferences>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : PresetStore {

    override val presets: Flow<List<StylePreset>> = store.data.map { prefs ->
        prefs.asMap().mapNotNull { (k, v) ->
            if (!k.name.startsWith(PREFIX) || v !is String) null
            else PresetCodec.decode(k.name.removePrefix(PREFIX), v)
        }.sortedBy { it.createdAt }
    }

    override suspend fun save(name: String, style: QrStyle): StylePreset? {
        val n = PresetRules.normalizeName(name)
        if (n.isEmpty()) return null
        var saved: StylePreset? = null
        store.edit { prefs ->
            val existing = prefs.asMap().mapNotNull { (k, v) ->
                if (!k.name.startsWith(PREFIX) || v !is String) null
                else PresetCodec.decode(k.name.removePrefix(PREFIX), v)
            }
            val id = PresetRules.idFor(n, existing, newId)
            val old = existing.firstOrNull { it.id == id }
            if (old == null && existing.size >= PresetRules.MAX_PRESETS) {
                existing.minByOrNull { it.createdAt }?.let { prefs.remove(stringPreferencesKey(PREFIX + it.id)) }
            }
            val p = StylePreset(id, n, PresetRules.storable(style), old?.createdAt ?: clock())
            prefs[stringPreferencesKey(PREFIX + id)] = PresetCodec.encode(p)
            saved = p
        }
        return saved
    }

    override suspend fun delete(id: String) {
        store.edit { it.remove(stringPreferencesKey(PREFIX + id)) }
    }

    companion object {
        private const val PREFIX = "preset_"

        fun from(context: Context): DataStorePresetStore = DataStorePresetStore(context.applicationContext.createPresetDataStore)
    }
}
