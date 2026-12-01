// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

import io.github.lucacraft89.mira.core.qrgen.DotShape
import io.github.lucacraft89.mira.core.qrgen.EyeBallShape
import io.github.lucacraft89.mira.core.qrgen.EyeFrameShape
import io.github.lucacraft89.mira.core.qrgen.GradientKind
import io.github.lucacraft89.mira.core.qrgen.QrGradient
import io.github.lucacraft89.mira.core.qrgen.QrLogo
import io.github.lucacraft89.mira.core.qrgen.QrStyle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetStoreTest {
    private val fancy = QrStyle(
        foreground = 0xFF102030.toInt(),
        background = 0xFFF8F8F8.toInt(),
        gradient = QrGradient(GradientKind.RADIAL, 0xFF000000.toInt(), 0xFF3F51B5.toInt(), 12.5f),
        dotShape = DotShape.CIRCLE,
        eyeFrameShape = EyeFrameShape.ROUNDED,
        eyeBallShape = EyeBallShape.DIAMOND,
        quietZoneModules = 2,
    )

    private fun store(): InMemoryPresetStore {
        var t = 100L
        var n = 0
        return InMemoryPresetStore(clock = { t++ }, newId = { "id${n++}" })
    }

    @Test fun codecRoundTrip() {
        val p = StylePreset("abc", "Città ☕ \"quoted\" 100%", fancy, 1234L)
        val back = PresetCodec.decode("abc", PresetCodec.encode(p))
        assertEquals(p, back)
    }

    @Test fun codecDropsLogo() {
        val withLogo = fancy.copy(logo = QrLogo("logo", 0.2f, 0.2f))
        val back = PresetCodec.decode("x", PresetCodec.encode(StylePreset("x", "n", withLogo, 1L)))!!
        assertNull(back.style.logo)
        assertEquals(fancy, back.style)
    }

    @Test fun codecRejectsGarbage() {
        assertNull(PresetCodec.decode("x", ""))
        assertNull(PresetCodec.decode("x", "name\nnot-a-number\n{}"))
        assertNull(PresetCodec.decode("x", "name\n1\nnot json"))
        assertNull(PresetCodec.decode("x", "%ZZ\n1\n{}"))
        assertNull(PresetCodec.decode("x", "%\n1\n{}"))
        assertNull(PresetCodec.decode("x", "\n1\n{}"))
        assertNotNull(PresetCodec.decode("x", "n\n1\n{}")) // missing keys use defaults
    }

    @Test fun percentDecodeInvertsEncode() {
        for (s in listOf("", "plain", "a b", "é中😀", "50%", "a/b?c=d&e")) {
            assertEquals(s, io.github.lucacraft89.mira.core.qrgen.Payloads.percentEncode(s).let { PresetCodec.percentDecode(it) })
        }
    }

    @Test fun saveListDelete() = runBlocking {
        val s = store()
        val a = s.save("  Night  ", fancy)!!
        val b = s.save("Day", QrStyle())!!
        assertEquals("Night", a.name)
        assertEquals(listOf("Night", "Day"), s.presets.first().map { it.name })
        s.delete(a.id)
        assertEquals(listOf(b), s.presets.first())
        s.delete("missing") // no-op
        assertEquals(1, s.presets.first().size)
    }

    @Test fun sameNameReplacesKeepingIdAndOrder() = runBlocking {
        val s = store()
        val first = s.save("Brand", QrStyle())!!
        s.save("Other", QrStyle())
        val again = s.save("brand", fancy)!!
        assertEquals(first.id, again.id)
        assertEquals(first.createdAt, again.createdAt)
        val list = s.presets.first()
        assertEquals(listOf("brand", "Other"), list.map { it.name })
        assertEquals(fancy, list[0].style)
    }

    @Test fun blankNameIsRejected() = runBlocking {
        val s = store()
        assertNull(s.save("   ", fancy))
        assertTrue(s.presets.first().isEmpty())
    }

    @Test fun logoIsNeverStored() = runBlocking {
        val s = store()
        val p = s.save("L", fancy.copy(logo = QrLogo("logo", 0.2f, 0.2f)))!!
        assertNull(p.style.logo)
    }

    @Test fun nameNormalisation() {
        assertEquals("a b c", PresetRules.normalizeName("  a \t b\n c "))
        assertEquals(PresetRules.MAX_NAME, PresetRules.normalizeName("x".repeat(100)).length)
        assertEquals("", PresetRules.normalizeName("  "))
    }

    @Test fun capDropsOldest() = runBlocking {
        val s = store()
        repeat(PresetRules.MAX_PRESETS + 3) { s.save("p$it", QrStyle()) }
        val names = s.presets.first().map { it.name }
        assertEquals(PresetRules.MAX_PRESETS, names.size)
        assertEquals("p3", names.first())
        assertNotEquals("p0", names.first())
    }

    @Test fun appliesToDraft() = runBlocking {
        val s = store()
        val p = s.save("x", fancy)!!
        val d = CreateDraft().withStyle(p.style)
        assertEquals(fancy, d.toStyle())
    }
}
