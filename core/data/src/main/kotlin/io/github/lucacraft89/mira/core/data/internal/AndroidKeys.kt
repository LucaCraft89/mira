// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** The Keystore-facing side of the store; the real implementation is [AndroidKeyProvider]. */
internal interface KeyProvider {
    /** RSA wrapper for the DB key; private key requires per-use user authentication. Creates the pair on demand. */
    fun authWrapper(): KeyWrapper

    /** AES-GCM wrapper without user authentication (lock disabled). Creates the key on demand. */
    fun plainWrapper(): KeyWrapper

    /** Cipher for the pending log: encrypt with the public key, decrypt with an auth-bound private key. */
    fun logCipher(): RecordCipher

    fun deleteAuthKeys()
    fun deletePlainKey()
    fun deleteLogKey()
    fun isDeviceSecure(): Boolean
}

private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val AUTH_TYPES = KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL

private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

/**
 * RSA-2048 pair in the Keystore whose private key requires user authentication.
 * [validitySeconds] = 0 means per-use authentication (needs a BiometricPrompt CryptoObject); > 0 means
 * the key may be used any number of times for that many seconds after a successful authentication.
 */
internal class KeystoreRsaSource(
    private val alias: String,
    private val validitySeconds: Int,
    private val authRequired: Boolean = true,
) : RsaKeySource {
    @Synchronized
    private fun ensure() {
        val ks = keyStore()
        if (ks.containsAlias(alias)) return
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
        if (authRequired) {
            builder.setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(validitySeconds, AUTH_TYPES)
                // Adding a fingerprint must not destroy the history (the device credential still protects it).
                .setInvalidatedByBiometricEnrollment(false)
        }
        val spec = builder.build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE).run {
            initialize(spec)
            generateKeyPair()
        }
    }

    override fun publicKey(): PublicKey {
        ensure()
        val kp = keyStore().getCertificate(alias).publicKey
        // Re-materialise as a plain key so encryption never needs the Keystore (and never needs auth).
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(kp.encoded))
    }

    override fun privateKey(): PrivateKey =
        keyStore().getKey(alias, null) as? PrivateKey ?: throw IllegalStateException("no private key for $alias")
}

internal class AndroidKeyProvider(private val context: Context) : KeyProvider {
    private val dbRsa = KeystoreRsaSource(DB_RSA, validitySeconds = 0)
    private val logRsa = KeystoreRsaSource(LOG_RSA, validitySeconds = LOG_VALIDITY_SECONDS)

    override fun authWrapper(): KeyWrapper = RsaKeyWrapper(dbRsa)

    override fun plainWrapper(): KeyWrapper = AesGcmKeyWrapper(::plainAesKey)

    override fun logCipher(): RecordCipher = HybridRecordCipher(logRsa)

    @Synchronized
    private fun plainAesKey(): SecretKey {
        val ks = keyStore()
        (ks.getKey(DB_AES, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(DB_AES, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    override fun deleteAuthKeys() = delete(DB_RSA)
    override fun deletePlainKey() = delete(DB_AES)
    override fun deleteLogKey() = delete(LOG_RSA)

    private fun delete(alias: String) {
        val ks = keyStore()
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }

    override fun isDeviceSecure(): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    companion object {
        const val DB_RSA = "mira.history.dbkey.rsa"
        const val DB_AES = "mira.history.dbkey.aes"
        const val LOG_RSA = "mira.history.log.rsa"

        /**
         * The pending-log private key is time-bound, not per-use: merging N records needs N RSA operations
         * and a per-use key would demand N biometric prompts. The unlock prompt that authorises the DB key
         * also opens this window.
         */
        const val LOG_VALIDITY_SECONDS = 30
    }
}
