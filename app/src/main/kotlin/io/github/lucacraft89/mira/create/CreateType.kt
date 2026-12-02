// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.create

/** The content types the Create screen can build a QR code for. */
enum class CreateType {
    URL, TEXT, WIFI, CONTACT, EMAIL, SMS, PHONE, LOCATION, EVENT, SEPA, CRYPTO;

    /** Stable lower-case token, used in file names. */
    val token: String get() = name.lowercase()

    companion object {
        private val HTTP_URL = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)

        /** Classifies shared text: a single http(s) URL is [URL], everything else [TEXT]. */
        fun detect(text: String): CreateType = if (HTTP_URL.matches(text.trim())) URL else TEXT
    }
}

/**
 * Hook for the history layer: called when the user saves a created code. History wiring
 * comes later, the default is [NoOp].
 */
fun interface CreatedSink {
    fun onCreated(text: String, formatName: String, type: CreateType)

    companion object {
        /** History format name of a generated QR code. */
        const val QR_CODE = "QR_CODE"
        val NoOp = CreatedSink { _, _, _ -> }
    }
}

/** Records a created QR code with the standard format name. */
fun CreatedSink.record(text: String, type: CreateType) = onCreated(text, CreatedSink.QR_CODE, type)
