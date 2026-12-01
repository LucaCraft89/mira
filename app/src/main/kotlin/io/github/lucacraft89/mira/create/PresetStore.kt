// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.Payloads
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/** A saved look. Presets never carry a logo (images are not stored). */
data class StylePreset(
    val id: String,
    val name: String,
    val style: QrStyle,
    val createdAt: Long,
)

interface PresetStore {
    /** Presets, oldest first. */
    val presets: Flow<List<StylePreset>>

    /**
     * Saves [style] under [name]. A preset with the same name (ignoring case) is replaced.
     * Returns null when [name] is blank.
     */
    suspend fun save(name: String, style: QrStyle): StylePreset?

    suspend fun delete(id: String)
}

/** Pure preset helpers shared by the stores. */
object PresetRules {
    const val MAX_NAME = 40
    const val MAX_PRESETS = 50

    fun normalizeName(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).trim()

    /** The look without the logo. */
    fun storable(style: QrStyle): QrStyle = style.copy(logo = null)

    /** Id to use for a save: the existing preset with the same name or a fresh one. */
    fun idFor(name: String, existing: List<StylePreset>, newId: () -> String): String =
        existing.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id ?: newId()
}

/**
 * Text form of one preset: three lines, `percent-encoded name`, `createdAt`, `style json`.
 * The id lives in the storage key.
 */
object PresetCodec {
    fun encode(p: StylePreset): String =
        Payloads.percentEncode(p.name) + "\n" + p.createdAt + "\n" + PresetRules.storable(p.style).toJson()

    fun decode(id: String, raw: String): StylePreset? {
        val lines = raw.split('\n', limit = 3)
        if (lines.size != 3) return null
        val name = percentDecode(lines[0])?.takeIf { it.isNotBlank() } ?: return null
        val created = lines[1].toLongOrNull() ?: return null
        val style = try { QrStyle.fromJson(lines[2]) } catch (e: Exception) { return null }
        return StylePreset(id, name, PresetRules.storable(style), created)
    }

    fun percentDecode(s: String): String? {
        val out = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%') {
                if (i + 3 > s.length) return null
                val v = s.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                out.write(v)
                i += 3
            } else {
                if (c.code > 127) return null
                out.write(c.code)
                i++
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}

/** In-memory store for tests and previews. */
class InMemoryPresetStore(
    initial: List<StylePreset> = emptyList(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : PresetStore {
    private val state = MutableStateFlow(initial)
    override val presets: Flow<List<StylePreset>> get() = state

    override suspend fun save(name: String, style: QrStyle): StylePreset? {
        val n = PresetRules.normalizeName(name)
        if (n.isEmpty()) return null
        var saved: StylePreset? = null
        state.update { list ->
            val id = PresetRules.idFor(n, list, newId)
            val old = list.firstOrNull { it.id == id }
            val p = StylePreset(id, n, PresetRules.storable(style), old?.createdAt ?: clock())
            saved = p
            if (old != null) list.map { if (it.id == id) p else it }
            else (list + p).takeLast(PresetRules.MAX_PRESETS)
        }
        return saved
    }

    override suspend fun delete(id: String) {
        state.update { list -> list.filterNot { it.id == id } }
    }
}
