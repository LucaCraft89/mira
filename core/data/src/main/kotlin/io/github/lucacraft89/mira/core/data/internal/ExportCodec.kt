// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
internal data class ExportEntry(
    val text: String,
    val format: String,
    val type: String,
    val source: String,
    val title: String? = null,
    val notes: String? = null,
    val pinned: Boolean = false,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val timesSeen: Int = 1,
)

/** The JSON document, plain or (once encrypted) the AES-GCM plaintext. */
@Serializable
internal data class ExportEnvelope(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAtMs: Long,
    val entries: List<ExportEntry>,
) {
    companion object {
        const val FORMAT = "mira-history"
        const val VERSION = 1
    }
}

internal sealed interface DecodeResult {
    data class Ok(val envelope: ExportEnvelope) : DecodeResult
    data object WrongPassword : DecodeResult
    data object Corrupt : DecodeResult
}

/**
 * File layouts.
 *
 * Plain: UTF-8 JSON [ExportEnvelope].
 *
 * Encrypted: `"MIRAHIST"(8) | fmtVersion(1) | iterations(4, BE) | salt(16) | nonce(12) | AES-256-GCM(ct+tag)`.
 * The whole 41-byte header is the GCM additional authenticated data, so changing the iteration count,
 * salt or version fails authentication. Key = PBKDF2-HMAC-SHA256(password, salt, iterations).
 */
internal class ExportCodec(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val minAcceptedIterations: Int = MIN_ACCEPTED_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encodePlain(envelope: ExportEnvelope): ByteArray =
        json.encodeToString(ExportEnvelope.serializer(), envelope).toByteArray(Charsets.UTF_8)

    fun encodeEncrypted(envelope: ExportEnvelope, password: CharArray): ByteArray {
        val salt = ByteArray(SALT).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER)
            .put(MAGIC).put(FMT_VERSION).putInt(iterations).put(salt).put(nonce).array()
        val key = deriveKey(password, salt, iterations)
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            c.updateAAD(header)
            return header + c.doFinal(encodePlain(envelope))
        } finally {
            key.fill(0)
        }
    }

    fun isEncrypted(data: ByteArray): Boolean =
        data.size >= MAGIC.size && data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /** Auto-detects the format. [password] is only needed for encrypted files. */
    fun decode(data: ByteArray, password: CharArray?): DecodeResult {
        if (isEncrypted(data)) return decodeEncrypted(data, password)
        var i = 0
        if (data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte()) i = 3
        while (i < data.size && data[i].toInt().toChar().isWhitespace()) i++
        if (i >= data.size || data[i] != '{'.code.toByte()) return DecodeResult.Corrupt
        return parse(data.copyOfRange(i, data.size))
    }

    private fun decodeEncrypted(data: ByteArray, password: CharArray?): DecodeResult {
        if (data.size < HEADER + 16) return DecodeResult.Corrupt
        val b = ByteBuffer.wrap(data)
        b.position(MAGIC.size)
        if (b.get() != FMT_VERSION) return DecodeResult.Corrupt
        val iter = b.getInt()
        if (iter < minAcceptedIterations || iter > MAX_ACCEPTED_ITERATIONS) return DecodeResult.Corrupt
        val salt = ByteArray(SALT).also(b::get)
        val nonce = ByteArray(NONCE).also(b::get)
        if (password == null) return DecodeResult.WrongPassword
        val key = try {
            deriveKey(password, salt, iter)
        } catch (_: GeneralSecurityException) {
            return DecodeResult.Corrupt
        }
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            c.updateAAD(data, 0, HEADER)
            val plain = c.doFinal(data, HEADER, data.size - HEADER)
            return parse(plain)
        } catch (_: AEADBadTagException) {
            // Wrong password and tampered ciphertext/header are indistinguishable by design.
            return DecodeResult.WrongPassword
        } catch (_: GeneralSecurityException) {
            return DecodeResult.Corrupt
        } finally {
            key.fill(0)
        }
    }

    private fun parse(bytes: ByteArray): DecodeResult = try {
        val env = json.decodeFromString(ExportEnvelope.serializer(), String(bytes, Charsets.UTF_8))
        if (env.format != ExportEnvelope.FORMAT || env.version < 1 || env.version > ExportEnvelope.VERSION) {
            DecodeResult.Corrupt
        } else {
            DecodeResult.Ok(env)
        }
    } catch (_: SerializationException) {
        DecodeResult.Corrupt
    } catch (_: IllegalArgumentException) {
        DecodeResult.Corrupt
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iter: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iter, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val DEFAULT_ITERATIONS = 600_000
        const val MIN_ACCEPTED_ITERATIONS = 100_000
        const val MAX_ACCEPTED_ITERATIONS = 10_000_000
        private val MAGIC = "MIRAHIST".toByteArray(Charsets.US_ASCII)
        private const val FMT_VERSION: Byte = 1
        private const val SALT = 16
        private const val NONCE = 12
        private val HEADER = MAGIC.size + 1 + 4 + SALT + NONCE
    }
}
