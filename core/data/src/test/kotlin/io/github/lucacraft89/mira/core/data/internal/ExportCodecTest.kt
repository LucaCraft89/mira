// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ExportCodecTest {
    // Low iteration counts keep the suite fast; one test below exercises the real default.
    private val codec = ExportCodec(iterations = 2_000, minAcceptedIterations = 1_000)
    private val pw = "correct horse".toCharArray()

    private val env = ExportEnvelope(
        exportedAtMs = 42,
        entries = listOf(
            ExportEntry("https://a.example", "QR_CODE", "URL", "Scanned", "A", "note", true, 1, 2, 3),
            ExportEntry("WIFI:S:Net;P:hunter2;;", "QR_CODE", "WIFI", "Created", null, null, false, 5, 6, 1),
            ExportEntry("ünïcödé 日本語 \n\"quoted\"", "CODE_128", "PLAIN_TEXT", "Scanned", null, null, false, 7, 8, 1),
        ),
    )

    private fun ok(r: DecodeResult) = (r as DecodeResult.Ok).envelope

    @Test fun encryptedRoundTrip() {
        val bytes = codec.encodeEncrypted(env, pw)
        assertTrue(codec.isEncrypted(bytes))
        assertEquals(env, ok(codec.decode(bytes, pw)))
    }

    @Test fun plainRoundTripAutoDetected() {
        val bytes = codec.encodePlain(env)
        assertFalse(codec.isEncrypted(bytes))
        assertEquals(env, ok(codec.decode(bytes, null)))
        assertEquals(env, ok(codec.decode(bytes, pw)))
    }

    @Test fun plainWithBomAndWhitespace() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), '\n'.code.toByte()) + codec.encodePlain(env)
        assertEquals(env, ok(codec.decode(bytes, null)))
    }

    @Test fun realDefaultIterationsRoundTrip() {
        val real = ExportCodec()
        val bytes = real.encodeEncrypted(env, pw)
        val iter = ByteBuffer.wrap(bytes).getInt(9)
        assertTrue(iter >= 600_000)
        assertEquals(env, ok(real.decode(bytes, pw)))
    }

    @Test fun wrongPassword() {
        val bytes = codec.encodeEncrypted(env, pw)
        assertEquals(DecodeResult.WrongPassword, codec.decode(bytes, "nope".toCharArray()))
        assertEquals(DecodeResult.WrongPassword, codec.decode(bytes, null))
    }

    @Test fun ciphertextTamperDetected() {
        val bytes = codec.encodeEncrypted(env, pw)
        for (pos in listOf(41, bytes.size / 2, bytes.size - 1)) {
            val t = bytes.copyOf().also { it[pos] = (it[pos].toInt() xor 1).toByte() }
            assertEquals("byte $pos", DecodeResult.WrongPassword, codec.decode(t, pw))
        }
    }

    @Test fun headerFieldsAreAuthenticated() {
        val bytes = codec.encodeEncrypted(env, pw)
        // salt (13..28), nonce (29..40): flipping any byte must fail authentication / key derivation.
        for (pos in listOf(13, 20, 28, 29, 35, 40)) {
            val t = bytes.copyOf().also { it[pos] = (it[pos].toInt() xor 1).toByte() }
            assertEquals("byte $pos", DecodeResult.WrongPassword, codec.decode(t, pw))
        }
    }

    @Test fun iterationCountIsAuthenticated() {
        val bytes = codec.encodeEncrypted(env, pw)
        // Change iterations to another acceptable value: the key differs AND the AAD differs.
        val t = bytes.copyOf()
        ByteBuffer.wrap(t).putInt(9, 2_001)
        assertEquals(DecodeResult.WrongPassword, codec.decode(t, pw))
    }

    @Test fun absurdIterationCountsRejectedAsCorrupt() {
        val bytes = codec.encodeEncrypted(env, pw)
        val low = bytes.copyOf().also { ByteBuffer.wrap(it).putInt(9, 1) }
        val high = bytes.copyOf().also { ByteBuffer.wrap(it).putInt(9, Int.MAX_VALUE) }
        assertEquals(DecodeResult.Corrupt, codec.decode(low, pw))
        assertEquals(DecodeResult.Corrupt, codec.decode(high, pw))
    }

    @Test fun unknownVersionByteIsCorrupt() {
        val bytes = codec.encodeEncrypted(env, pw)
        bytes[8] = 9
        assertEquals(DecodeResult.Corrupt, codec.decode(bytes, pw))
    }

    @Test fun truncatedFileIsCorrupt() {
        val bytes = codec.encodeEncrypted(env, pw)
        assertEquals(DecodeResult.Corrupt, codec.decode(bytes.copyOf(30), pw))
        // Truncating the ciphertext breaks the GCM tag.
        assertEquals(DecodeResult.WrongPassword, codec.decode(bytes.copyOf(bytes.size - 5), pw))
    }

    @Test fun garbageIsCorrupt() {
        assertEquals(DecodeResult.Corrupt, codec.decode(ByteArray(0), null))
        assertEquals(DecodeResult.Corrupt, codec.decode("hello".toByteArray(), null))
        assertEquals(DecodeResult.Corrupt, codec.decode(ByteArray(500) { it.toByte() }, pw))
        assertEquals(DecodeResult.Corrupt, codec.decode("{\"not\":\"ours\"}".toByteArray(), null))
        assertEquals(DecodeResult.Corrupt, codec.decode("{ broken json".toByteArray(), null))
    }

    @Test fun futureEnvelopeVersionIsCorrupt() {
        val future = """{"format":"mira-history","version":99,"exportedAtMs":1,"entries":[]}"""
        assertEquals(DecodeResult.Corrupt, codec.decode(future.toByteArray(), null))
    }

    @Test fun unknownFieldsAreIgnored() {
        val j = """{"format":"mira-history","version":1,"exportedAtMs":1,"extra":true,"entries":
            [{"text":"x","format":"f","type":"t","source":"Scanned","firstSeenMs":1,"lastSeenMs":2,"future":1}]}"""
        assertEquals(1, ok(codec.decode(j.toByteArray(), null)).entries.size)
    }

    @Test fun saltAndNonceAreFreshPerExport() {
        val a = codec.encodeEncrypted(env, pw)
        val b = codec.encodeEncrypted(env, pw)
        assertFalse(a.copyOfRange(13, 41).contentEquals(b.copyOfRange(13, 41)))
        assertFalse(a.contentEquals(b))
    }

    @Test fun passwordIsNotModified() {
        val p = pw.copyOf()
        codec.decode(codec.encodeEncrypted(env, p), p)
        assertArrayEquals(pw, p)
    }

    @Test fun encryptedFileDoesNotLeakContent() {
        val s = String(codec.encodeEncrypted(env, pw), Charsets.ISO_8859_1)
        assertFalse(s.contains("hunter2"))
        assertFalse(s.contains("example"))
    }
}
