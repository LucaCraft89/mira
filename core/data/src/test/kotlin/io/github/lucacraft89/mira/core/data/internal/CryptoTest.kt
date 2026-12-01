// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Software stand-in for the Keystore pair. */
internal class SoftRsa(val pair: KeyPair = gen()) : RsaKeySource {
    override fun publicKey(): PublicKey = pair.public
    override fun privateKey(): PrivateKey = pair.private

    companion object {
        fun gen(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }
}

class CryptoTest {
    private val dbKey = ByteArray(32) { it.toByte() }

    @Test fun rsaWrapperRoundTrip() {
        val w = RsaKeyWrapper(SoftRsa())
        val wrapped = w.wrap(dbKey)
        assertFalse(wrapped.contentEquals(dbKey))
        val cipher = w.beginUnwrap(wrapped)
        assertArrayEquals(dbKey, w.unwrap(wrapped, cipher))
        assertArrayEquals(dbKey, w.unwrap(wrapped, null))
    }

    @Test fun rsaWrapperIsRandomised() {
        val w = RsaKeyWrapper(SoftRsa())
        assertFalse(w.wrap(dbKey).contentEquals(w.wrap(dbKey)))
    }

    @Test fun rsaWrapperRejectsWrongKey() {
        val wrapped = RsaKeyWrapper(SoftRsa()).wrap(dbKey)
        assertThrows(GeneralSecurityException::class.java) { RsaKeyWrapper(SoftRsa()).unwrap(wrapped, null) }
    }

    @Test fun aesWrapperRoundTripAndTamper() {
        val k: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val w = AesGcmKeyWrapper { k }
        val wrapped = w.wrap(dbKey)
        assertEquals(12 + 32 + 16, wrapped.size)
        assertArrayEquals(dbKey, w.unwrap(wrapped, null))
        wrapped[20] = (wrapped[20].toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { w.unwrap(wrapped, null) }
    }

    @Test fun hybridRoundTripLargePayload() {
        val c = HybridRecordCipher(SoftRsa())
        val big = ByteArray(10_000) { (it * 31).toByte() } // far beyond one RSA block
        assertArrayEquals(big, c.decrypt(c.encrypt(big)))
    }

    @Test fun hybridEncryptNeedsOnlyThePublicKey() {
        val pair = SoftRsa.gen()
        val encryptOnly = HybridRecordCipher(object : RsaKeySource {
            override fun publicKey() = pair.public
            override fun privateKey(): PrivateKey = error("private key must not be touched")
        })
        val blob = encryptOnly.encrypt("secret".toByteArray())
        assertArrayEquals("secret".toByteArray(), HybridRecordCipher(SoftRsa(pair)).decrypt(blob))
    }

    @Test fun hybridCiphertextHidesPlaintextAndIsRandomised() {
        val c = HybridRecordCipher(SoftRsa())
        val a = c.encrypt("WIFI:S:x;P:hunter2;;".toByteArray())
        assertFalse(String(a, Charsets.ISO_8859_1).contains("hunter2"))
        assertFalse(a.contentEquals(c.encrypt("WIFI:S:x;P:hunter2;;".toByteArray())))
    }

    @Test fun hybridDetectsTamperEverywhere() {
        val c = HybridRecordCipher(SoftRsa())
        val blob = c.encrypt("payload".toByteArray())
        for (pos in listOf(0, 1, 5, blob.size / 2, blob.size - 1)) {
            val t = blob.copyOf().also { it[pos] = (it[pos].toInt() xor 0x40).toByte() }
            assertThrows("byte $pos", Exception::class.java) { c.decrypt(t) }
        }
    }

    @Test fun hybridRejectsTruncatedBlobs() {
        val c = HybridRecordCipher(SoftRsa())
        val blob = c.encrypt("payload".toByteArray())
        assertThrows(Exception::class.java) { c.decrypt(blob.copyOf(blob.size - 3)) }
        assertThrows(IllegalArgumentException::class.java) { c.decrypt(ByteArray(2)) }
    }
}
