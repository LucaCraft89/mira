// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.history

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

/** Why an unlock attempt did not finish. */
enum class UnlockError {
    /** The user dismissed the prompt: no message needed. */
    CANCELLED,

    /** Authentication or the key failed: show "couldn't unlock". */
    FAILED,

    /** No FragmentActivity host, or biometrics unavailable. */
    UNAVAILABLE,
}

/** Thin wrapper around [BiometricPrompt] with a [BiometricPrompt.CryptoObject] (SPEC section 4). */
internal object HistoryBiometric {
    private const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

    /** Error codes that mean "the user backed out", not "something is wrong". */
    fun isUserCancel(errorCode: Int): Boolean = when (errorCode) {
        BiometricPrompt.ERROR_USER_CANCELED,
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        BiometricPrompt.ERROR_CANCELED,
        -> true
        else -> false
    }

    fun errorFor(errorCode: Int): UnlockError = when {
        isUserCancel(errorCode) -> UnlockError.CANCELLED
        errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT ||
            errorCode == BiometricPrompt.ERROR_HW_UNAVAILABLE ||
            errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS ||
            errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> UnlockError.UNAVAILABLE
        else -> UnlockError.FAILED
    }

    /**
     * Shows the prompt for [cipher]. [onAuthenticated] receives the now-authorised cipher (pass it to
     * `HistoryStore.finishUnlock`). A single failed attempt (wrong finger) is not reported: the prompt stays up.
     */
    fun authenticate(
        activity: FragmentActivity,
        cipher: Cipher,
        title: String,
        subtitle: String,
        onAuthenticated: (Cipher) -> Unit,
        onError: (UnlockError) -> Unit,
    ) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onAuthenticated(result.cryptoObject?.cipher ?: cipher)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errorFor(errorCode))
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .setConfirmationRequired(false)
            .build()
        try {
            BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
                .authenticate(info, BiometricPrompt.CryptoObject(cipher))
        } catch (e: IllegalArgumentException) {
            onError(UnlockError.UNAVAILABLE)
        } catch (e: IllegalStateException) {
            onError(UnlockError.FAILED)
        }
    }
}

/** Walks the [ContextWrapper] chain to the hosting [FragmentActivity] (null in previews). */
internal fun Context.findFragmentActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}
