// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.integration

/** Where an incoming intent (shortcut, Quick Settings tile, share sheet) wants to go. */
sealed interface LaunchRequest {
    data object Scan : LaunchRequest
    data object Create : LaunchRequest
    data object History : LaunchRequest

    /** `ACTION_SEND text/plain`: show a fullscreen QR straight away. */
    data class ShareText(val text: String) : LaunchRequest

    /** `ACTION_SEND` with an image MIME type: decode the QR(s) in the image. [uri] is the `EXTRA_STREAM` content Uri. */
    data class ShareImage(val uri: Any) : LaunchRequest
}

object LaunchActions {
    const val SCAN = "io.github.lucacraft89.mira.action.SCAN"
    const val CREATE = "io.github.lucacraft89.mira.action.CREATE"
    const val HISTORY = "io.github.lucacraft89.mira.action.HISTORY"
}

/** Pure mapping from intent fields to a [LaunchRequest], so it can be unit tested without Android. */
object LaunchRequestParser {
    private const val ACTION_SEND = "android.intent.action.SEND"
    const val MAX_SHARED_TEXT = 4000

    /**
     * @param stream the `EXTRA_STREAM` Uri (any type here to stay JVM-testable)
     * @return null when the intent is not one we handle (plain launcher start, unknown action, empty share).
     */
    fun parse(action: String?, mimeType: String?, text: CharSequence?, stream: Any?): LaunchRequest? = when (action) {
        LaunchActions.SCAN -> LaunchRequest.Scan
        LaunchActions.CREATE -> LaunchRequest.Create
        LaunchActions.HISTORY -> LaunchRequest.History
        ACTION_SEND -> when {
            mimeType?.startsWith("image/") == true && stream != null -> LaunchRequest.ShareImage(stream)
            mimeType == "text/plain" || mimeType?.startsWith("text/") == true -> {
                val t = text?.toString()?.trim().orEmpty()
                if (t.isEmpty()) null else LaunchRequest.ShareText(t.take(MAX_SHARED_TEXT))
            }
            else -> null
        }
        else -> null
    }
}
